# LanCast Beam2

**把 Samsung Galaxy Beam 2（SM-G3858，Android 4.2.2）變成實用第二螢幕的局域網投屏工具。**

![Samsung Galaxy Beam 2](https://img.shields.io/badge/Samsung-Galaxy%20Beam%202%20(SM--G3858)-1428A0?style=flat-square)
![Android 4.2+](https://img.shields.io/badge/Android-4.2%2B-3DDC84?style=flat-square&logo=android&logoColor=white)
![Windows 10/11](https://img.shields.io/badge/Windows-10%2F11-0078D4?style=flat-square&logo=windows&logoColor=white)
![License MIT](https://img.shields.io/badge/license-MIT-blue?style=flat-square)
![Android CI](https://github.com/Helmet-space/LanCast-Beam2/actions/workflows/android.yml/badge.svg)

**下載：** [最新 APK / Release](https://github.com/Helmet-space/LanCast-Beam2/releases/latest)

> 非官方社群專案，與 Samsung 無任何隸屬或背書關係。Samsung、Galaxy Beam 為其各自權利人的商標。

LanCast 是一套「新手機 → 舊 Android 顯示器」的局域網投屏工具，特別針對 **Samsung Galaxy Beam 2** 的 480×800 螢幕與內建投影機最佳化：

- **發送端**：Android （Android 5.0+ 理論上可用）、iOS 26（ReplayKit）或 Windows 10/11。
- **接收端**：Samsung Galaxy Beam 2 / Android 4.2（API 17），使用 MediaCodec 硬解 H.264 並顯示在 SurfaceView。
- **網路**：同一 Wi-Fi / 局域網，TCP 傳輸，UDP 廣播發現；不需要網際網路、不需要雲端。

> 這是一個可建置、可延伸的 MVP，不是已經在大量舊裝置上驗證過的商業產品。Beam 2 的硬體解碼器與 1 GB RAM 有其限制，請務必按 [docs/TESTING.md](docs/TESTING.md) 在實機上測試。

## 功能

- Android 14 使用 MediaProjection + MediaCodec Surface 編碼 H.264 Baseline，經 TCP 發送。
- iOS 26 使用 ReplayKit Broadcast Upload Extension + VideoToolbox 硬體編碼，經 TCP 發送。
- 獨立音訊：Android 14 以 `AudioPlaybackCapture` 擷取其他 App 播放音訊，iOS 以 ReplayKit `audioApp` 擷取，Windows 以 WASAPI loopback 擷取；轉為 PCM16 後由 Beam 2 的 `AudioTrack` 播放。發送端靜音不影響接收端音量（實際仍依 App/裝置音訊政策）。
- Beam 2 接收端自動監聽、UDP 廣播發現、MediaCodec 解碼、等比例全螢幕顯示；上方「橫向／直向」按鈕可在投屏中旋轉畫面。
- 接收端會按實際螢幕（Beam 2 為 480×800）回報 `maxDim` / `maxPixels`，發送端自動降低編碼負擔。
- 發送端可手動輸入 IP，也可掃描同一局域網的接收端。
- **Windows 發送端**：WinForms + FFmpeg `h264_mf`，主螢幕 + WASAPI 系統音訊，免安裝執行。
- 內置「使用說明」：3 步快速開始、iPhone 步驟、連線檢查、常見問題與小技巧。
- 新版介面：接收端沉浸式狀態列／自動隱藏控制卡；發送端步驟進度、裝置清單、狀態卡與說明入口。
- 斷線自動回到等待狀態；發送端網路堆積時丟幀並等待下一個 IDR，避免延遲越積越大。
- 接收端保持螢幕常亮、沉浸式全螢幕。

## 不包含（目前）

- AAC 音訊壓縮（v1 使用未壓縮 PCM16，44.1/48 kHz stereo 約 1.4 Mbps）。
- 精確 A/V sync（目前聲音可能領先慢速解碼的畫面）。
- 反向觸控/滑鼠控制。
- 加密與身份驗證；協議僅適用於可信局域網。
- HEVC/H.265（Android 4.2 普遍不支援）。
- 旋轉螢幕後的自動重建（請停止並重新開始投屏）。

## 為什麼是 Beam 2

Samsung Galaxy Beam 2（SM-G3858）是 2014 年Samsung推出的投影手機：

| 項目 | 規格 |
|---|---|
| 螢幕 | 4.66 吋 TFT，480 × 800 |
| 系統 | Android 4.2.2 Jelly Bean |
| 處理器 / RAM | 1.2 GHz 四核心 / 1 GB |
| 投影機 | 內建 WVGA（800 × 480）投影 |
| 型號 | SM-G3858 |

它有一塊可以投到牆上的投影機，卻卡在 Android 4.2：沒有現代投屏協議、瀏覽器與 App 支援也逐漸消失。LanCast 的目標很單純——**讓 Beam 2 變成 Android 14 / iPhone 的無線第二螢幕**，看簡報、導航、監控畫面、播放照片都更實用。

Beam 2 專屬設定、投影技巧與限制見 [docs/BEAM2.md](docs/BEAM2.md)。

## 架構

```
Android 14 / iOS 26                          Android 4.2 receiver
┌─────────────────────────┐                 ┌──────────────────────────┐
│ Screen capture           │                 │ UDP 47820 discovery      │
│  MediaProjection /       │  UDP discover   │ TCP 47821 server         │
│  ReplayKit               │ ──────────────► │                          │
│        │                 │                 │        │                 │
│  H.264 encoder           │  TCP frames     │  H.264 MediaCodec        │
│  MediaCodec / VideoToolbox│ ──────────────► │  decoder → SurfaceView   │
└─────────────────────────┘                 └──────────────────────────┘
```

協議細節見 [docs/PROTOCOL.md](docs/PROTOCOL.md)，執行緒與延遲設計見 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 目錄

```
.
├─ android/                 Android Gradle 工程（minSdk 17，targetSdk 35）
├─ ios/                     XcodeGen 工程（App + Broadcast Upload Extension）
├─ windows/                 Windows 10/11 發送端（WinForms + FFmpeg + NAudio）
├─ .github/workflows/       GitHub Actions Android / Windows 建置
├─ docs/
│  ├─ BEAM2.md              Beam 2 專屬設定與投影技巧
│  ├─ PROTOCOL.md
│  ├─ ARCHITECTURE.md
│  └─ TESTING.md
├─ scripts/
│  ├─ build-android.ps1
│  ├─ protocol-selftest.ps1
│  └─ make_ui_icons.py
├─ tools/
│  ├─ ProtocolSelfTest.java
│  └─ probe_receiver.py
├─ CHANGELOG.md
└─ LICENSE
```

## 建置 Android APK

需求：JDK 17、Android SDK Platform 35、Build-Tools 35.0.0。

```powershell
cd android
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug
```

輸出：`android/app/build/outputs/apk/debug/app-debug.apk`。

也可以使用：

```powershell
Set-ExecutionPolicy -Scope Process Bypass
.\scripts\build-android.ps1 -JdkHome "C:\Program Files\Android\Android Studio\jbr"
```

安裝到 Beam 2 / Android 4.2 接收端（從 GitHub Releases 下載 `lancast-debug.apk`）：

```powershell
adb install -r lancast-debug.apk
```

> Android 4.2 的 `adb` 可能需要較舊的 platform-tools；Android SDK 35 的 adb 仍可與 4.2 通訊，但部分 OEM 驅動需要手動安裝。

## Windows 發送端

Windows 10/11 可直接使用免安裝版：

1. 下載 [LanCastSender-win64.zip](https://github.com/Helmet-space/LanCast-Beam2/releases/latest/download/LanCastSender-win64.zip)
2. 解壓縮，執行 `LanCastSender.exe`
3. 輸入 Beam 2 的 IP；「音訊延遲」預設 500 ms，若聲音比畫面快就調高，聲音比畫面慢就調低
4. 按「開始投屏」

Windows 版包含 `ffmpeg.exe` 與 `NAudio.dll`；使用主螢幕 + WASAPI 系統音訊。詳細說明與自行建置方式見 [windows/README.md](windows/README.md)。

```powershell
cd windows
Set-ExecutionPolicy -Scope Process Bypass
.\build.ps1
```

## 建置 iOS（需要 macOS + Xcode）

iOS 的系統級螢幕錄製只能透過 ReplayKit Broadcast Upload Extension 實現，**必須在 macOS 上用 Xcode 簽名建置**，不能在 Windows 上編譯。詳細步驟與常見錯誤見 [ios/README.md](ios/README.md)。

1. 安裝 XcodeGen：`brew install xcodegen`。
2. 在 `ios/` 執行 `xcodegen generate`，開啟 `LanCast.xcodeproj`。
3. 在 Xcode 的 Signing & Capabilities 中為 **LanCast** 和 **BroadcastUploadExtension**（產品名 LanCastBroadcast）兩個 target 設定同一個 Apple Developer Team。
4. 為兩個 target 啟用 **App Groups**，group id 必須是 `group.com.lancast.screenlink`（或同時修改 `project.yml`、entitlements、`SharedConfig.swift`）。
5. 真機執行 LanCast，填寫接收端 IP，先點「測試接收端連線」觸發 iOS 本地網路權限。
6. 點「開始系統螢幕錄製」→ 選擇 **LanCast Broadcast** → 開始直播。
7. 停止：控制中心紅色錄製膠囊 → 停止。

注意：

- ReplayKit 擴充功能有約 50 MB 記憶體上限；本實作使用 VideoToolbox 硬編碼、無中間影像快取。
- iOS 26 仍支援 ReplayKit Broadcast Upload Extension；Apple 已在 iOS 27 開始引導使用 ScreenCaptureKit/SCContentSharingPicker，屆時需另做適配。
- App Group 與 ReplayKit 擴充功能通常需要付費 Apple Developer 帳號；免費帳號可能無法啟用 App Groups。

## 使用

### Samsung Beam 2 / Android 4.2 接收端

1. 安裝並開啟 LanCast。
2. 保持頁面在前景，記下螢幕下方顯示的 `192.168.x.x:47821`。
3. 等待發送端連線。

### Android 14 發送端

1. 開啟 LanCast → 點「從此裝置發送」。
2. 輸入接收端 IP（或點「搜尋局域網接收端」）。
3. 點「開始投屏」，依序允許「錄音」與「錄製或投射螢幕」。允許錄音才有聲音；拒絕仍可只投畫面。
4. 通知欄會顯示前景服務；點「停止投屏」結束。

### iOS 26 發送端

見上方 iOS 章節。

### App 內使用說明

- 接收端右上角「說明」按鈕，或畫面中央的「第一次使用？點這裡看 3 步設定」。
- 發送端右上角「說明」按鈕，或頁面下方的「第一次使用？」卡片。
- 說明頁包含：Android 14 三步驟、iPhone 步驟、連線檢查清單、常見問題與小技巧。

## 已知限制

- **Android 4.2 解碼延遲**：部分 4.2 裝置的 MediaCodec 會緩衝 6–10 幀，端到端延遲可能 300–800 ms；這是舊解碼器行為，應用層無法完全消除。
- **編碼器差異**：發送端先嘗試 Baseline + Level 3.1；若廠商編碼器拒絕，會退回預設 profile。接收端仍以 H.264 Baseline 解碼為主。
- **旋轉**：發送端在投屏開始時決定解碼尺寸；旋轉後請停止並重新開始。iOS 擴充功能在尺寸變化時會重建編碼器，但接收端重配可能中斷 1–2 秒。
- **音訊來源限制**：Android 只擷取允許 playback capture 的 App；通話、受 DRM 保護或 `allowAudioPlaybackCapture=false` 的音訊不會被擷取。iOS 只處理 ReplayKit 提供的 `audioApp`。
- **A/V sync**：v1 沒有精確同步；Beam 2 解碼器較慢時，聲音可能領先畫面。
- **Windows 限制**：只擷取主螢幕；4K 全螢幕可能低於 30 fps；需要 FFmpeg `h264_mf` 與 NAudio；執行檔未簽章，SmartScreen 可能警告。
- **音訊頻寬**：PCM16 44.1 kHz stereo 約 1.41 Mbps；Wi-Fi 較慢時可只投畫面。
- **安全**：無加密/認證；不要在不可信網路使用。建議僅在家庭/實驗室 LAN。
- **iOS 本地網路權限**：必須允許；否則擴充功能無法連線。先在主 App 點「測試接收端連線」。
- **路由器 AP 隔離**：若開啟，兩台裝置無法互相發現/連線。

## 驗證狀態

- Android 工程已在本機使用 JDK 17 + Android SDK 35 編譯（見建置日誌）。
- 新版 UI 與內置說明頁已通過 Android 資源編譯與 lint（0 errors）；尚未在真實 4.2 螢幕上做視覺預覽。
- 音訊管線已通過編譯與協議自測；尚未在真實 Android 14 / Beam 2 上驗證 playback capture、靜音與 A/V sync。
- 協議編解碼有獨立的 Java 自測（`scripts/protocol-selftest.ps1`）。
- iOS 工程與 Swift 原始碼已提供，但**未在 macOS/Xcode 上編譯**，也**未在真實 iPhone 上執行**。
- 未在真實 Samsung Galaxy Beam 2 / Android 4.2 裝置上做解碼、投影與延遲測試；請按 [docs/BEAM2.md](docs/BEAM2.md) 與 [docs/TESTING.md](docs/TESTING.md) 驗證。

## 安全與隱私

- 所有畫面只在同一局域網內傳輸，不經過任何伺服器。
- 傳輸未加密，同一 LAN 上的其他裝置理論上可嗅探；如需在辦公室/公共網路使用，應在協議上加入 TLS 或應用層加密。
- 發送端每次開始投屏都需要系統螢幕錄製授權（Android 14 與 iOS 均如此）。

## 後續可做

1. AAC 音訊壓縮（降低 PCM 頻寬）。
2. TLS + 配對碼/指紋驗證。
3. 接收端解碼能力上報（profile/level/最大解析度），發送端自動選參數。
4. 旋轉/解析度動態重建。
5. 反向觸控（Android 4.2 接收端觸控 → 發送端 Accessibility 注入）。
6. 自適應位元速率與 FEC（UDP 模式）。

## 授權與商標

本專案以 [MIT License](LICENSE) 釋出。Samsung、Galaxy Beam 為 Samsung 或其關係企業的商標；本專案為獨立社群工具，與 Samsung 無隸屬、贊助或背書關係。
