import Foundation
import CoreMedia

final class BroadcastPipeline {
    private let queue = DispatchQueue(label: "com.lancast.broadcast.pipeline")
    private var encoder: H264Encoder?
    private var audioConverter: AudioPCMConverter?
    private var sender: FrameSender?
    private var running = false
    private var firstFrame = true
    private var firstAudio = true

    func start() {
        let host = SharedConfig.receiverHost.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else {
            SharedConfig.setStatus("錯誤：請先在 LanCast App 中填寫接收端 IP。")
            return
        }
        let port = UInt16(clamping: SharedConfig.receiverPort)
        let sender = FrameSender(host: host, port: port)
        let encoder = H264Encoder()
        encoder.onFrame = { [weak sender] data, ptsUs, keyframe, config in
            guard let sender else { return }
            if let config {
                sender.sendConfig(width: config.width, height: config.height,
                                  sps: config.sps, pps: config.pps)
            }
            sender.sendVideo(data: data, ptsUs: ptsUs, keyframe: keyframe)
        }
        let audio = AudioPCMConverter()
        audio.onConfig = { [weak sender] sampleRate, channels in
            sender?.sendAudioConfig(sampleRate: sampleRate, channels: channels)
        }
        audio.onData = { [weak sender] data, ptsUs in
            sender?.sendAudio(data: data, ptsUs: ptsUs)
        }
        queue.async { [weak self] in
            guard let self else { return }
            self.encoder = encoder
            self.audioConverter = audio
            self.sender = sender
            self.running = true
            self.firstFrame = true
            self.firstAudio = true
            sender.start()
        }
    }

    func handle(_ sampleBuffer: CMSampleBuffer) {
        queue.async { [weak self] in
            guard let self, self.running, let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else {
                return
            }
            let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
            self.encoder?.encode(pixelBuffer: pixelBuffer, pts: pts)
            if self.firstFrame {
                self.firstFrame = false
                SharedConfig.setStatus("正在發送畫面…")
            }
        }
    }

    func handleAudio(_ sampleBuffer: CMSampleBuffer) {
        queue.async { [weak self] in
            guard let self, self.running else { return }
            self.audioConverter?.handle(sampleBuffer)
            if self.firstAudio {
                self.firstAudio = false
                SharedConfig.setStatus("正在發送畫面與音訊…")
            }
        }
    }

    func stop() {
        queue.sync {
            self.running = false
            self.encoder?.invalidate()
            self.audioConverter = nil
            self.sender?.stop()
            self.encoder = nil
            self.sender = nil
        }
    }
}
