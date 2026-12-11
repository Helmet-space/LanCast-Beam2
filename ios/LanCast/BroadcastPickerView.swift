import SwiftUI
import ReplayKit

/// The system broadcast picker is the only supported way to start a ReplayKit
/// broadcast. The picker is made almost transparent and laid over a normal button.
struct BroadcastPickerView: UIViewRepresentable {
    func makeUIView(context: Context) -> RPSystemBroadcastPickerView {
        let view = RPSystemBroadcastPickerView(frame: .zero)
        view.preferredExtension = SharedConfig.broadcastExtensionID
        view.showsMicrophoneButton = false
        view.backgroundColor = .clear
        return view
    }

    func updateUIView(_ uiView: RPSystemBroadcastPickerView, context: Context) {
        uiView.preferredExtension = SharedConfig.broadcastExtensionID
        uiView.showsMicrophoneButton = false
    }
}
