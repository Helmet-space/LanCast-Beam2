# iOS 發送端（ReplayKit Broadcast Upload Extension）

iOS 的系統級螢幕錄製只能由 **ReplayKit Broadcast Upload Extension** 完成。這個目錄提供：

- `LanCast`：SwiftUI 主 App，設定接收端 IP、測試連線、啟動系統廣播選擇器。
- `BroadcastUploadExtension`：ReplayKit 擴展，VideoToolbox 硬體編碼 H.264，AudioPCMConverter 轉 PCM16，Network.framework TCP 發送。
- `Shared/SharedConfig.swift`：主 App 與擴展共享的 App Group 設定。

> 本工程尚未在 macOS/Xcode 上編譯，也尚未在真實 iPhone 上執行。請按以下步驟在 Xcode 中修正簽名/編譯問題。

## 1. 需求

- macOS + Xcode（支援 iOS 26 SDK 的版本）。
- XcodeGen：`brew install xcodegen`。
- Apple Developer 帳號（App Group + ReplayKit 擴展通常需要付費帳號）。
- 一台 iPhone（iOS 26）。

## 2. 生成工程

```bash
cd lancast/ios
xcodegen generate
open LanCast.xcodeproj
```

`project.yml` 會產生兩個 target：

| Target | Bundle ID |
|---|---|
| LanCast | `com.lancast.screenlink` |
| BroadcastUploadExtension（產品 LanCastBroadcast） | `com.lancast.screenlink.broadcast` |

## 3. 簽名與 App Group

1. 在 Xcode 選中 **LanCast** target → Signing & Capabilities：
   - 選擇 Team。
   - 確認 Bundle Identifier。
   - 新增 **App Groups**：`group.com.lancast.screenlink`。
2. 對 **BroadcastUploadExtension** target 做同樣設定，必須使用**同一個** App Group。
3. 在 Apple Developer 後台建立對應的 App Group，並把兩個 App ID 都加入。
4. 如果修改了 group id，請同步修改：
   - `ios/project.yml` 的兩個 entitlements 路徑不變，但內容中的 group；
   - `LanCast/LanCast.entitlements`
   - `BroadcastUploadExtension/BroadcastUploadExtension.entitlements`
   - `Shared/SharedConfig.swift` 的 `appGroupID`
   - `SharedConfig.broadcastExtensionID`（如果改了擴展 Bundle ID）

## 4. 運行

1. 真機運行 LanCast。
2. 輸入 Android 4.2 接收端的 IP 和 47821。
3. 點「測試接收端連線」；首次會彈出「本地網路」權限，必須允許。
4. 點「開始系統螢幕錄製」→ 在系統彈窗選 **LanCast Broadcast** → 開始直播。
5. 停止：控制中心紅色錄製膠囊 → 停止。

## 5. 關鍵 Info.plist

擴展的 `Info.plist` 必須是：

```xml
<key>NSExtension</key>
<dict>
    <key>NSExtensionPointIdentifier</key>
    <string>com.apple.broadcast-services-upload</string>
    <key>NSExtensionPrincipalClass</key>
    <string>$(PRODUCT_MODULE_NAME).SampleHandler</string>
    <key>RPBroadcastProcessMode</key>
    <string>RPBroadcastProcessModeSampleBuffer</string>
</dict>
```

注意：

- `RPBroadcastProcessMode` **必須直接放在 `NSExtension` 下**，不能放 `NSExtensionAttributes`，也不能放根層；否則 App Store Connect 會報「not specified」。
- 擴展的 `NSExtensionPointIdentifier` 是 `com.apple.broadcast-services-upload`（連字號，不是點）。
- `NSExtensionPrincipalClass` 使用 `$(PRODUCT_MODULE_NAME).SampleHandler`。

## 6. 實作重點

- ReplayKit 提供原生解析度（常見 >3 MP）；`H264Encoder` 用 `VTPixelTransferSession` 縮放到 ≤1280 長邊、≤921600 像素、≤3600 macroblocks，符合 Android 4.2 常見的 H.264 Level 3.1。
- VideoToolbox 輸出 AVCC；發送前轉成 Annex-B，Android MediaCodec 才能解。
- SPS/PPS 從 `CMVideoFormatDescriptionGetH264ParameterSetAtIndex` 提取，前置 `00 00 00 01` 後作為 `VIDEO_CONFIG` 發送。
- TCP 有界隊列：video 8 幀、audio 24 塊；網絡塞車時 video 清空等 IDR，audio 丟最舊的一塊。
- `audioApp` 經 `AudioPCMConverter` 轉成 interleaved PCM16LE（44.1/48 kHz、mono/stereo），使用 v1 `AUDIO_CONFIG`/`AUDIO` 發送。`showsMicrophoneButton=false`，不擷取麥克風。
- 發送端靜音不應影響 ReplayKit `audioApp`；接收端仍有自己的音量。實際仍依 App/Apple 音訊政策。
- iOS 音訊尚未在真機驗證；若 `audioApp` 沒有 sample buffer，會自動只送畫面。
- 擴展記憶體上限約 50 MB：最多 3 幀待編碼，像素緩衝池 3 個，不保留歷史。

## 7. 常見問題

| 現象 | 原因/處理 |
|---|---|
| 擴展不出現在廣播選擇器 | Info.plist 的 `NSExtensionPointIdentifier`/`NSExtensionPrincipalClass` 錯誤；或擴展未簽名/未嵌入 |
| 選擇擴展後立即退出 | 擴展 crash；用 Xcode → Debug → Attach to Process 或 Console.app 查看 `LanCastBroadcast` 日誌 |
| 連不上接收端 | 先允許本地網路；確認同一 Wi-Fi、IP/端口；用 `tools/probe_receiver.py` 在 PC 測試 |
| 畫面比例錯誤 | ReplayKit 的方向/尺寸；本實作會按像素緩衝尺寸縮放，接收端等比例顯示 |
| 黑屏但已連線 | SPS/PPS/config 未送達；查看 Console 的 `VTCompressionSessionCreate`/config 日誌 |
| App Store 上傳被拒 | 確認 `RPBroadcastProcessMode` 直接位於 `NSExtension` 下 |

## 8. 用 PC 探針測試

如果沒有 Android 4.2 設備，可在 PC 執行：

```bash
python tools/probe_receiver.py --out capture.h264
```

iPhone 填 PC 的 IP，即可驗證 HELLO/config/video 是否正常；用 `ffplay -f h264 capture.h264` 播放。
