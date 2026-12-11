import Foundation
import Dispatch
import VideoToolbox
import CoreMedia
import CoreVideo

/// Hardware H.264 encoder for ReplayKit video buffers. VideoToolbox emits AVCC
/// (length-prefixed NAL units); this class converts each access unit to Annex-B
/// before handing it to the sender, because Android MediaCodec decoders expect
/// Annex-B start codes.
///
/// ReplayKit delivers native-resolution frames (often > 3 MP). Android 4.2 devices
/// commonly only decode H.264 Level 3.1 (1280x720 / 921600 pixels), so the source
/// buffer is scaled with VTPixelTransferSession before encoding.
final class H264Encoder {
    struct Config: Equatable {
        let width: Int
        let height: Int
        let sps: Data
        let pps: Data
    }

    /// Called on the encoder's serial queue: (annex-B access unit, pts µs, keyframe, config).
    var onFrame: ((Data, UInt64, Bool, Config?) -> Void)?

    private let queue = DispatchQueue(label: "com.lancast.h264.encoder")
    private let queueKey = DispatchSpecificKey<UInt8>()
    private let stateLock = NSLock()
    private var pendingFrames = 0
    private var session: VTCompressionSession?
    private var width = 0
    private var height = 0
    private var lastConfig: Config?
    private var sentConfig = false
    private var invalidated = false

    private var transferSession: VTPixelTransferSession?
    private var pixelBufferPool: CVPixelBufferPool?
    private var poolWidth = 0
    private var poolHeight = 0
    private var poolFormat: OSType = 0

    private static let maxDimension = 1280
    private static let maxPixels = 921600

    init() {
        queue.setSpecific(key: queueKey, value: 1)
    }

    func encode(pixelBuffer: CVPixelBuffer, pts: CMTime) {
        stateLock.lock()
        if pendingFrames >= 3 {
            stateLock.unlock()
            return
        }
        pendingFrames += 1
        stateLock.unlock()

        queue.async { [weak self] in
            guard let self else { return }
            defer {
                self.stateLock.lock()
                self.pendingFrames -= 1
                self.stateLock.unlock()
            }
            guard !self.invalidated else { return }
            let sourceWidth = CVPixelBufferGetWidth(pixelBuffer)
            let sourceHeight = CVPixelBufferGetHeight(pixelBuffer)
            guard sourceWidth >= 2, sourceHeight >= 2 else { return }

            let target = H264Encoder.fit(width: sourceWidth, height: sourceHeight)
            let buffer: CVPixelBuffer
            if target.w == sourceWidth && target.h == sourceHeight {
                buffer = pixelBuffer
            } else {
                guard let scaled = self.scaledBuffer(pixelBuffer, width: target.w, height: target.h) else {
                    return
                }
                buffer = scaled
            }
            self.encodeBuffer(buffer, pts: pts, width: target.w, height: target.h)
        }
    }

    func invalidate() {
        let work = { [weak self] in
            guard let self else { return }
            self.invalidated = true
            if let session = self.session {
                VTCompressionSessionCompleteFrames(session, untilPresentationTimeStamp: .invalid)
                VTCompressionSessionInvalidate(session)
            }
            self.session = nil
            if let transfer = self.transferSession {
                VTPixelTransferSessionInvalidate(transfer)
            }
            self.transferSession = nil
            self.pixelBufferPool = nil
            self.onFrame = nil
        }
        // Synchronous so BroadcastPipeline can safely drop its strong reference
        // afterwards; VTCompressionSessionInvalidate must run before deallocation.
        if DispatchQueue.getSpecific(key: queueKey) != nil {
            work()
        } else {
            queue.sync(execute: work)
        }
    }

    private func encodeBuffer(_ buffer: CVPixelBuffer, pts: CMTime, width: Int, height: Int) {
        if session == nil || width != self.width || height != self.height {
            createSession(width: width, height: height)
        }
        guard let session = self.session else { return }
        let status = VTCompressionSessionEncodeFrame(
            session,
            imageBuffer: buffer,
            presentationTimeStamp: pts,
            duration: .invalid,
            frameProperties: nil,
            sourceFrameRefcon: nil,
            infoFlagsOut: nil
        )
        if status != noErr {
            NSLog("LanCast: VTCompressionSessionEncodeFrame failed: \(status)")
        }
    }

    private func createSession(width: Int, height: Int) {
        if let old = session {
            VTCompressionSessionCompleteFrames(old, untilPresentationTimeStamp: .invalid)
            VTCompressionSessionInvalidate(old)
        }
        session = nil
        lastConfig = nil
        sentConfig = false
        self.width = width
        self.height = height

        let callback: VTCompressionOutputCallback = { refcon, _, status, _, sampleBuffer in
            guard let refcon, status == noErr, let sampleBuffer else { return }
            let encoder = Unmanaged<H264Encoder>.fromOpaque(refcon).takeUnretainedValue()
            encoder.receive(sampleBuffer)
        }

        var newSession: VTCompressionSession?
        let status = VTCompressionSessionCreate(
            allocator: kCFAllocatorDefault,
            width: Int32(width),
            height: Int32(height),
            codecType: kCMVideoCodecType_H264,
            encoderSpecification: nil,
            imageBufferAttributes: nil,
            compressedDataAllocator: nil,
            outputCallback: callback,
            refcon: Unmanaged.passUnretained(self).toOpaque(),
            compressionSessionOut: &newSession
        )
        guard status == noErr, let created = newSession else {
            NSLog("LanCast: VTCompressionSessionCreate failed: \(status)")
            return
        }

        setProperty(created, kVTCompressionPropertyKey_RealTime, kCFBooleanTrue)
        setProperty(created, kVTCompressionPropertyKey_ProfileLevel,
                    kVTProfileLevel_H264_Baseline_AutoLevel)
        setProperty(created, kVTCompressionPropertyKey_AllowFrameReordering, kCFBooleanFalse)
        setProperty(created, kVTCompressionPropertyKey_H264EntropyMode,
                    kVTH264EntropyMode_CAVLC)
        setProperty(created, kVTCompressionPropertyKey_AverageBitRate,
                    NSNumber(value: 4_000_000))
        setProperty(created, kVTCompressionPropertyKey_ExpectedFrameRate, NSNumber(value: 30))
        setProperty(created, kVTCompressionPropertyKey_MaxKeyFrameIntervalDuration,
                    NSNumber(value: 2))
        setProperty(created, kVTCompressionPropertyKey_MaxKeyFrameInterval, NSNumber(value: 60))
        VTCompressionSessionPrepareToEncodeFrames(created)
        session = created
    }

    private func setProperty(_ session: VTCompressionSession, _ key: CFString, _ value: CFTypeRef?) {
        let status = VTSessionSetProperty(session, key: key, value: value)
        if status != noErr {
            NSLog("LanCast: VTSessionSetProperty \(key) failed: \(status)")
        }
    }

    private func scaledBuffer(_ source: CVPixelBuffer, width: Int, height: Int) -> CVPixelBuffer? {
        if transferSession == nil {
            var transfer: VTPixelTransferSession?
            let status = VTPixelTransferSessionCreate(allocator: kCFAllocatorDefault,
                                                      pixelTransferSessionOut: &transfer)
            guard status == noErr, let transfer else {
                NSLog("LanCast: VTPixelTransferSessionCreate failed: \(status)")
                return nil
            }
            transferSession = transfer
        }
        guard let transfer = transferSession else { return nil }

        let format = CVPixelBufferGetPixelFormatType(source)
        if pixelBufferPool == nil || poolWidth != width || poolHeight != height
            || poolFormat != format {
            var pool: CVPixelBufferPool?
            let poolAttributes = [
                kCVPixelBufferPoolMinimumBufferCountKey: 3
            ] as CFDictionary
            let bufferAttributes = [
                kCVPixelBufferWidthKey: width,
                kCVPixelBufferHeightKey: height,
                kCVPixelBufferPixelFormatTypeKey: format,
                kCVPixelBufferIOSurfacePropertiesKey: [:]
            ] as CFDictionary
            let status = CVPixelBufferPoolCreate(kCFAllocatorDefault, poolAttributes,
                                                 bufferAttributes, &pool)
            guard status == kCVReturnSuccess, let pool else {
                NSLog("LanCast: CVPixelBufferPoolCreate failed: \(status)")
                return nil
            }
            pixelBufferPool = pool
            poolWidth = width
            poolHeight = height
            poolFormat = format
        }
        guard let pool = pixelBufferPool else { return nil }

        var destination: CVPixelBuffer?
        let allocStatus = CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool,
                                                             &destination)
        guard allocStatus == kCVReturnSuccess, let destination else {
            NSLog("LanCast: CVPixelBufferPoolCreatePixelBuffer failed: \(allocStatus)")
            return nil
        }
        let transferStatus = VTPixelTransferSessionTransferImage(transfer, from: source,
                                                                 to: destination)
        guard transferStatus == noErr else {
            NSLog("LanCast: VTPixelTransferSessionTransferImage failed: \(transferStatus)")
            return nil
        }
        return destination
    }

    private func receive(_ sampleBuffer: CMSampleBuffer) {
        queue.async { [weak self, sampleBuffer] in
            self?.process(sampleBuffer)
        }
    }

    private func process(_ sampleBuffer: CMSampleBuffer) {
        guard session != nil, !invalidated else { return }
        guard let format = CMSampleBufferGetFormatDescription(sampleBuffer),
              let block = CMSampleBufferGetDataBuffer(sampleBuffer) else {
            return
        }

        var keyframe = true
        if let attachments = CMSampleBufferGetSampleAttachmentsArray(
            sampleBuffer, createIfNecessary: false) as? [[String: Any]] {
            if let notSync = attachments.first?[kCMSampleAttachmentKey_NotSync as String] as? Bool {
                keyframe = !notSync
            }
        }

        if let config = makeConfig(from: format) {
            if lastConfig != config {
                lastConfig = config
                sentConfig = false
            }
        }

        let length = CMBlockBufferGetDataLength(block)
        guard length > 0 else { return }
        var bytes = [UInt8](repeating: 0, count: length)
        let copyStatus = bytes.withUnsafeMutableBytes { raw -> OSStatus in
            guard let base = raw.baseAddress else { return -1 }
            return CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: length,
                                              destination: base)
        }
        guard copyStatus == noErr else { return }

        let annexB = H264Encoder.annexB(from: bytes)
        guard !annexB.isEmpty else { return }

        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let seconds = CMTimeGetSeconds(pts)
        let ptsUs = seconds.isFinite ? UInt64(max(0.0, seconds) * 1_000_000) : 0

        var configToSend: Config?
        if !sentConfig, let config = lastConfig {
            configToSend = config
            sentConfig = true
        }
        onFrame?(annexB, ptsUs, keyframe, configToSend)
    }

    private func makeConfig(from format: CMFormatDescription) -> Config? {
        var count = 0
        let countStatus = CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
            format,
            parameterSetIndex: 0,
            parameterSetPointerOut: nil,
            parameterSetSizeOut: nil,
            parameterSetCountOut: &count,
            nalUnitHeaderLengthOut: nil
        )
        guard countStatus == noErr, count >= 2 else { return nil }

        var spsPointer: UnsafePointer<UInt8>?
        var spsSize = 0
        let spsStatus = CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
            format,
            parameterSetIndex: 0,
            parameterSetPointerOut: &spsPointer,
            parameterSetSizeOut: &spsSize,
            parameterSetCountOut: nil,
            nalUnitHeaderLengthOut: nil
        )
        var ppsPointer: UnsafePointer<UInt8>?
        var ppsSize = 0
        let ppsStatus = CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
            format,
            parameterSetIndex: 1,
            parameterSetPointerOut: &ppsPointer,
            parameterSetSizeOut: &ppsSize,
            parameterSetCountOut: nil,
            nalUnitHeaderLengthOut: nil
        )
        guard spsStatus == noErr, ppsStatus == noErr,
              let sps = spsPointer, let pps = ppsPointer else {
            return nil
        }

        var spsData = Data()
        spsData.append(contentsOf: [0, 0, 0, 1] as [UInt8])
        spsData.append(contentsOf: UnsafeBufferPointer(start: sps, count: spsSize))
        var ppsData = Data()
        ppsData.append(contentsOf: [0, 0, 0, 1] as [UInt8])
        ppsData.append(contentsOf: UnsafeBufferPointer(start: pps, count: ppsSize))

        // Prefer the dimensions carried in the SPS/format description. This avoids
        // pairing stale in-flight frames with a new width/height after rotation.
        let dimensions = CMVideoFormatDescriptionGetDimensions(format)
        let configWidth = dimensions.width > 0 ? Int(dimensions.width) : width
        let configHeight = dimensions.height > 0 ? Int(dimensions.height) : height
        return Config(width: configWidth, height: configHeight, sps: spsData, pps: ppsData)
    }

    private static func fit(width: Int, height: Int) -> (w: Int, h: Int) {
        var scale = 1.0
        let longSide = max(width, height)
        if longSide > maxDimension {
            scale = Double(maxDimension) / Double(longSide)
        }
        let pixels = Double(width) * Double(height) * scale * scale
        if pixels > Double(maxPixels) {
            scale *= sqrt(Double(maxPixels) / pixels)
        }
        var w = max(2, Int(floor(Double(width) * scale)) & ~1)
        var h = max(2, Int(floor(Double(height) * scale)) & ~1)
        while w * h > maxPixels {
            if w >= h && w > 2 {
                w -= 2
            } else if h > 2 {
                h -= 2
            } else {
                break
            }
        }
        // Level 3.1 caps a frame at 3600 macroblocks, not just 921600 pixels.
        while macroBlocks(width: w, height: h) > 3600 {
            if w >= h && w > 2 {
                w -= 2
            } else if h > 2 {
                h -= 2
            } else {
                break
            }
        }
        return (w, h)
    }

    private static func macroBlocks(width: Int, height: Int) -> Int {
        return ((width + 15) / 16) * ((height + 15) / 16)
    }

    private static func annexB(from bytes: [UInt8]) -> Data {
        var output = Data(capacity: bytes.count + 16)
        var offset = 0
        while offset + 4 <= bytes.count {
            let length = (Int(bytes[offset]) << 24)
                | (Int(bytes[offset + 1]) << 16)
                | (Int(bytes[offset + 2]) << 8)
                | Int(bytes[offset + 3])
            offset += 4
            guard length > 0, offset + length <= bytes.count else { break }
            output.append(0)
            output.append(0)
            output.append(0)
            output.append(1)
            output.append(contentsOf: bytes[offset..<offset + length])
            offset += length
        }
        return output
    }
}
