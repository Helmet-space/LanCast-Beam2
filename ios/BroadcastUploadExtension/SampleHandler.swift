import ReplayKit
import CoreMedia

final class SampleHandler: RPBroadcastSampleHandler {
    private let pipeline = BroadcastPipeline()

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        SharedConfig.setStatus("正在初始化編碼器…")
        pipeline.start()
    }

    override func broadcastPaused() {
        SharedConfig.setStatus("系統螢幕錄製已暫停")
    }

    override func broadcastResumed() {
        SharedConfig.setStatus("系統螢幕錄製已恢復")
    }

    override func broadcastFinished() {
        SharedConfig.setStatus("系統螢幕錄製已結束")
        pipeline.stop()
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer,
                                      with sampleBufferType: RPSampleBufferType) {
        switch sampleBufferType {
        case .video:
            pipeline.handle(sampleBuffer)
        case .audioApp:
            pipeline.handleAudio(sampleBuffer)
        default:
            break
        }
    }
}
