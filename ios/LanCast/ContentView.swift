import SwiftUI
import Combine
import ReplayKit
import UIKit

struct ContentView: View {
    @State private var host: String = SharedConfig.receiverHost
    @State private var port: String = String(SharedConfig.receiverPort)
    @State private var status: String = SharedConfig.broadcastStatus
    @State private var testing = false

    private let timer = Timer.publish(every: 1.0, on: .main, in: .common).autoconnect()

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    header
                    receiverFields
                    testButton
                    broadcastButton
                    statusCard
                    instructions
                }
                .padding(20)
            }
            .background(Color(uiColor: .systemGroupedBackground))
            .navigationTitle("LanCast")
            .navigationBarTitleDisplayMode(.inline)
        }
        .onReceive(timer) { _ in
            if !testing {
                status = SharedConfig.broadcastStatus
            }
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("把 iPhone 螢幕投到 Android 4.2")
                .font(.title2)
                .fontWeight(.bold)
            Text("iPhone 使用系統 ReplayKit 擷取螢幕，H.264 編碼後透過局域網發送；接收端為 Android 4.2 裝置。")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var receiverFields: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("接收端位址")
                .font(.subheadline)
                .fontWeight(.semibold)
            TextField("192.168.1.23", text: $host)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.numbersAndPunctuation)
                .textFieldStyle(.roundedBorder)
                .onChange(of: host) { _, newValue in
                    SharedConfig.receiverHost = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
                }
            HStack(spacing: 12) {
                Text("連接埠")
                    .font(.subheadline)
                    .fontWeight(.semibold)
                TextField("47821", text: $port)
                    .keyboardType(.numberPad)
                    .textFieldStyle(.roundedBorder)
                    .frame(width: 110)
                    .onChange(of: port) { _, newValue in
                        if let value = Int(newValue), (1...65535).contains(value) {
                            SharedConfig.receiverPort = value
                        }
                    }
            }
        }
        .padding(16)
        .background(Color(uiColor: .secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    private var testButton: some View {
        Button {
            testConnection()
        } label: {
            HStack {
                Image(systemName: "network")
                Text(testing ? "正在測試…" : "測試接收端連線")
                    .fontWeight(.semibold)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
        }
        .buttonStyle(.bordered)
        .disabled(testing)
    }

    private var broadcastButton: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 14)
                .fill(Color.accentColor)
            HStack(spacing: 8) {
                Image(systemName: "record.circle")
                Text("開始系統螢幕錄製")
                    .fontWeight(.bold)
            }
            .foregroundStyle(.white)
            BroadcastPickerView()
                .opacity(0.02)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .frame(height: 58)
        .accessibilityLabel("開始系統螢幕錄製")
    }

    private var statusCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("狀態")
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(status)
                .font(.subheadline)
                .foregroundStyle(statusColor)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(Color(uiColor: .secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    private var instructions: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("使用步驟")
                .font(.headline)
            step("1", "在 Android 4.2 接收端開啟 LanCast，記下螢幕下方顯示的 IP。")
            step("2", "在上方填寫接收端 IP 和連接埠 47821，點“測試接收端連線”。")
            step("3", "點“開始系統螢幕錄製”，在系統彈窗中選擇 LanCast Broadcast，再點“開始直播”。")
            step("4", "可回到桌面或開啟任意 App。停止時從控制中心點紅色錄製膠囊，選擇停止。")
            Text("提示：iOS 的“本地網路”權限必須允許；若擴充功能無法連線，先在 App 內點測試連線觸發授權。App Group 與 ReplayKit 擴充功能需要 Apple 開發者帳號簽名。")
                .font(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.bottom, 20)
    }

    private func step(_ number: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text(number)
                .font(.caption)
                .fontWeight(.bold)
                .foregroundStyle(.white)
                .frame(width: 22, height: 22)
                .background(Circle().fill(Color.accentColor))
            Text(text)
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var statusColor: Color {
        if status.contains("失敗") || status.contains("錯誤") || status.contains("無法") || status.contains("逾時") {
            return .red
        }
        if status.contains("已連線") || status.contains("已開始") || status.contains("正在發送") {
            return .green
        }
        return .primary
    }

    private func testConnection() {
        let trimmed = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let portValue = UInt16(port), portValue > 0 else {
            status = "請填寫有效的接收端 IP 和連接埠。"
            return
        }
        testing = true
        status = "正在測試 \(trimmed):\(portValue)…"
        LocalNetworkPrimer.test(host: trimmed, port: portValue) { ok, message in
            testing = false
            status = message
            SharedConfig.setStatus(message)
        }
    }
}
