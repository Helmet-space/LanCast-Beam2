import Foundation
import CoreMedia
import AudioToolbox

/// Converts ReplayKit audio sample buffers to interleaved PCM16LE for the Android
/// receiver. ReplayKit commonly delivers 32-bit float, non-interleaved audio; this
/// class also accepts 16/32-bit integer PCM and downmixes >2 channels to stereo.
final class AudioPCMConverter {
    var onConfig: ((Int, Int) -> Void)?
    var onData: ((Data, UInt64) -> Void)?

    private var lastSampleRate = 0
    private var lastChannels = 0

    func handle(_ sampleBuffer: CMSampleBuffer) {
        guard let formatDescription = CMSampleBufferGetFormatDescription(sampleBuffer),
              let asbdPointer = CMAudioFormatDescriptionGetStreamBasicDescription(formatDescription) else {
            return
        }
        let asbd = asbdPointer.pointee
        let frames = CMSampleBufferGetNumSamples(sampleBuffer)
        guard frames > 0, asbd.mFormatID == kAudioFormatLinearPCM else { return }

        let sourceChannels = Int(asbd.mChannelsPerFrame)
        guard sourceChannels > 0 else { return }
        let outputChannels = min(2, sourceChannels)
        let sampleRate = Int(asbd.mSampleRate.rounded())
        guard sampleRate >= 8000, sampleRate <= 48000 else { return }

        let flags = asbd.mFormatFlags
        let isFloat = (flags & kAudioFormatFlagIsFloat) != 0
        let isNonInterleaved = (flags & kAudioFormatFlagIsNonInterleaved) != 0
        let bits = Int(asbd.mBitsPerChannel)
        guard isFloat || bits == 16 || bits == 32 else { return }

        let bufferList = AudioBufferList.allocate(maximumBuffers: sourceChannels)
        defer { free(bufferList.unsafeMutablePointer) }
        var blockBuffer: CMBlockBuffer?
        let status = CMSampleBufferGetAudioBufferListWithRetainedBlockBuffer(
            sampleBuffer,
            bufferListSizeNeededOut: nil,
            bufferListOut: bufferList.unsafeMutablePointer,
            bufferListSize: AudioBufferList.sizeInBytes(maximumBuffers: sourceChannels),
            blockBufferAllocator: kCFAllocatorDefault,
            blockBufferMemoryAllocator: kCFAllocatorDefault,
            flags: kCMSampleBufferFlag_AudioBufferList_Assure16ByteAlignment,
            blockBufferOut: &blockBuffer
        )
        guard status == noErr else { return }

        var output = Data(capacity: frames * outputChannels * 2)
        for frame in 0..<frames {
            for channel in 0..<outputChannels {
                let bufferIndex = isNonInterleaved ? channel : 0
                guard bufferIndex < bufferList.count else { continue }
                let buffer = bufferList[bufferIndex]
                guard let data = buffer.mData else { continue }
                let sampleIndex: Int
                if isNonInterleaved {
                    sampleIndex = frame
                } else {
                    sampleIndex = frame * sourceChannels + channel
                }
                let bytesPerSample = max(1, bits / 8)
                let sampleCount = Int(buffer.mDataByteSize) / bytesPerSample
                guard sampleIndex < sampleCount else { continue }

                let value: Int16
                if isFloat {
                    let samples = data.assumingMemoryBound(to: Float.self)
                    let raw = samples[sampleIndex]
                    let clamped = raw.isFinite ? max(-1.0, min(1.0, raw)) : 0.0
                    value = Int16(clamped * 32767.0)
                } else if bits == 16 {
                    let samples = data.assumingMemoryBound(to: Int16.self)
                    value = samples[sampleIndex]
                } else {
                    let samples = data.assumingMemoryBound(to: Int32.self)
                    value = Int16(truncatingIfNeeded: samples[sampleIndex] >> 16)
                }
                output.append(UInt8(truncatingIfNeeded: value))
                output.append(UInt8(truncatingIfNeeded: value >> 8))
            }
        }
        guard !output.isEmpty else { return }

        if sampleRate != lastSampleRate || outputChannels != lastChannels {
            lastSampleRate = sampleRate
            lastChannels = outputChannels
            onConfig?(sampleRate, outputChannels)
        }

        let pts = CMSampleBufferGetPresentationTimeStamp(sampleBuffer)
        let seconds = CMTimeGetSeconds(pts)
        let ptsUs = seconds.isFinite ? UInt64(max(0.0, seconds) * 1_000_000) : 0
        onData?(output, ptsUs)
    }
}
