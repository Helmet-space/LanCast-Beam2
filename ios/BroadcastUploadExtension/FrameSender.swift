import Foundation
import Network
import UIKit

/// TCP sender for the LanCast protocol. All state is confined to `queue`.
/// Video is dropped from the front of a bounded queue when the LAN cannot keep up;
/// the encoder produces an IDR every two seconds, so the receiver recovers quickly.
final class FrameSender {
    private enum FrameType: UInt8 {
        case hello = 1
        case videoConfig = 3
        case video = 4
        case bye = 5
        case audioConfig = 16
        case audio = 17
    }

    private let host: String
    private let port: UInt16
    private let queue = DispatchQueue(label: "com.lancast.frame.sender")
    private let maxVideoPending = 8
    private let maxAudioPending = 24

    private var connection: NWConnection?
    private var ready = false
    private var started = false
    private var stopped = false
    private var sending = false
    private var helloNeeded = false
    private var reconnectScheduled = false
    private var waitingForKeyframe = true
    private var generation = 0

    private var pendingVideo: [Data] = []
    private var pendingAudio: [Data] = []
    private var configFrame: Data?
    private var lastConfigFrame: Data?
    private var audioConfigFrame: Data?
    private var lastAudioConfigFrame: Data?
    private var preferAudio = true

    init(host: String, port: UInt16) {
        self.host = host
        self.port = port
    }

    func start() {
        queue.async { [weak self] in
            guard let self, !self.started else { return }
            self.started = true
            self.connect()
        }
    }

    func sendConfig(width: Int, height: Int, sps: Data, pps: Data) {
        queue.async { [weak self] in
            guard let self, !self.stopped else { return }
            var payload = Data()
            payload.appendUInt32(UInt32(clamping: width))
            payload.appendUInt32(UInt32(clamping: height))
            payload.appendUInt32(UInt32(clamping: sps.count))
            payload.append(sps)
            payload.appendUInt32(UInt32(clamping: pps.count))
            payload.append(pps)
            self.configFrame = self.makeFrame(type: .videoConfig, payload: payload)
            self.lastConfigFrame = self.configFrame
            self.pendingVideo.removeAll()
            self.waitingForKeyframe = true
            self.pump()
        }
    }

    func sendVideo(data: Data, ptsUs: UInt64, keyframe: Bool) {
        queue.async { [weak self] in
            guard let self, self.ready, !self.stopped else { return }
            if self.waitingForKeyframe && !keyframe {
                return
            }
            if keyframe {
                self.waitingForKeyframe = false
            }
            var payload = Data()
            payload.appendUInt64(ptsUs)
            payload.append(keyframe ? 1 : 0)
            payload.append(data)
            let frame = self.makeFrame(type: .video, payload: payload)
            if self.pendingVideo.count >= self.maxVideoPending {
                self.pendingVideo.removeAll()
                self.waitingForKeyframe = true
                if !keyframe {
                    return
                }
            }
            self.pendingVideo.append(frame)
            self.pump()
        }
    }

    func sendAudioConfig(sampleRate: Int, channels: Int) {
        queue.async { [weak self] in
            guard let self, !self.stopped else { return }
            var payload = Data()
            payload.appendUInt32(UInt32(clamping: sampleRate))
            payload.appendUInt32(UInt32(clamping: channels))
            payload.appendUInt32(1) // PCM16LE
            self.audioConfigFrame = self.makeFrame(type: .audioConfig, payload: payload)
            self.lastAudioConfigFrame = self.audioConfigFrame
            self.pendingAudio.removeAll()
            self.pump()
        }
    }

    func sendAudio(data: Data, ptsUs: UInt64) {
        queue.async { [weak self] in
            guard let self, self.ready, !self.stopped, !data.isEmpty else { return }
            var payload = Data()
            payload.appendUInt64(ptsUs)
            payload.append(data)
            let frame = self.makeFrame(type: .audio, payload: payload)
            if self.pendingAudio.count >= self.maxAudioPending {
                self.pendingAudio.removeFirst()
            }
            self.pendingAudio.append(frame)
            self.pump()
        }
    }

    func stop() {
        queue.async { [weak self] in
            guard let self else { return }
            let wasReady = self.ready
            let oldConnection = self.connection
            self.stopped = true
            self.ready = false
            self.started = false
            self.generation += 1
            self.pendingVideo.removeAll()
            self.pendingAudio.removeAll()
            self.configFrame = nil
            self.audioConfigFrame = nil
            self.connection = nil
            guard let connection = oldConnection else { return }
            if wasReady {
                let payload = Data("{\"reason\":\"broadcast_stopped\"}".utf8)
                let bye = self.makeFrame(type: .bye, payload: payload)
                connection.send(content: bye, completion: .contentProcessed { _ in
                    connection.cancel()
                })
            } else {
                connection.cancel()
            }
        }
    }

    private func connect() {
        guard !stopped else { return }
        generation += 1
        let currentGeneration = generation
        connection?.cancel()
        connection = nil
        ready = false
        helloNeeded = true
        waitingForKeyframe = true
        pendingVideo.removeAll()
        pendingAudio.removeAll()
        configFrame = lastConfigFrame
        audioConfigFrame = lastAudioConfigFrame
        preferAudio = true

        guard let nwPort = NWEndpoint.Port(rawValue: port) else {
            SharedConfig.setStatus("連線失敗：連接埠無效。")
            return
        }
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        tcp.connectionTimeout = 5
        let parameters = NWParameters(tls: nil, tcp: tcp)
        let newConnection = NWConnection(host: NWEndpoint.Host(host), port: nwPort,
                                         using: parameters)
        connection = newConnection
        newConnection.stateUpdateHandler = { [weak self] state in
            guard let self, currentGeneration == self.generation else { return }
            switch state {
            case .ready:
                self.ready = true
                self.reconnectScheduled = false
                self.helloNeeded = true
                SharedConfig.setStatus("已連線接收端，正在發送畫面…")
                self.pump()
            case .failed(let error):
                self.connectionFailed("連線失敗：\(error.localizedDescription)")
            case .waiting(let error):
                self.ready = false
                SharedConfig.setStatus("等待接收端：\(error.localizedDescription)")
            case .cancelled:
                self.ready = false
            default:
                break
            }
        }
        newConnection.start(queue: queue)
    }

    private func connectionFailed(_ message: String) {
        guard !stopped else { return }
        ready = false
        sending = false
        waitingForKeyframe = true
        pendingVideo.removeAll()
        pendingAudio.removeAll()
        connection?.cancel()
        connection = nil
        SharedConfig.setStatus(message)
        scheduleReconnect()
    }

    private func scheduleReconnect() {
        guard !stopped, !reconnectScheduled else { return }
        reconnectScheduled = true
        queue.asyncAfter(deadline: .now() + 1.5) { [weak self] in
            guard let self, !self.stopped else { return }
            self.reconnectScheduled = false
            self.connect()
        }
    }

    private func pump() {
        guard ready, !sending, !stopped, let connection else { return }
        var frame: Data?
        if helloNeeded {
            helloNeeded = false
            frame = makeHelloFrame()
        } else if let config = audioConfigFrame {
            audioConfigFrame = nil
            frame = config
        } else if let config = configFrame {
            configFrame = nil
            frame = config
        } else if preferAudio, !pendingAudio.isEmpty {
            frame = pendingAudio.removeFirst()
            preferAudio = false
        } else if !pendingVideo.isEmpty {
            frame = pendingVideo.removeFirst()
            preferAudio = true
        } else if !pendingAudio.isEmpty {
            frame = pendingAudio.removeFirst()
            preferAudio = false
        }
        guard let frame else { return }
        sending = true
        let currentGeneration = generation
        connection.send(content: frame, completion: .contentProcessed { [weak self] error in
            guard let self, currentGeneration == self.generation else { return }
            self.sending = false
            if let error {
                self.connectionFailed("發送失敗：\(error.localizedDescription)")
            } else {
                self.pump()
            }
        })
    }

    private func makeHelloFrame() -> Data {
        let info: [String: Any] = [
            "v": 1,
            "name": UIDevice.current.name,
            "codec": "avc"
        ]
        let json = (try? JSONSerialization.data(withJSONObject: info)) ?? Data("{}".utf8)
        return makeFrame(type: .hello, payload: json)
    }

    private func makeFrame(type: FrameType, payload: Data) -> Data {
        var data = Data(capacity: payload.count + 5)
        data.appendUInt32(UInt32(clamping: payload.count))
        data.append(type.rawValue)
        data.append(payload)
        return data
    }
}

private extension Data {
    mutating func appendUInt32(_ value: UInt32) {
        var bigEndian = value.bigEndian
        withUnsafeBytes(of: &bigEndian) { raw in
            for byte in raw {
                append(byte)
            }
        }
    }

    mutating func appendUInt64(_ value: UInt64) {
        var bigEndian = value.bigEndian
        withUnsafeBytes(of: &bigEndian) { raw in
            for byte in raw {
                append(byte)
            }
        }
    }
}
