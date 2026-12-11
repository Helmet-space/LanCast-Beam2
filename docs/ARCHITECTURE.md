# Architecture

## 1. 目標與取捨

需求是「Android 14 或 iOS 26 → Android 4.2」的局域網投屏。最難的約束不是發送端，而是 **Android 4.2 的解碼器與記憶體**：

- API 17 有 `MediaCodec`（API 16+），但沒有穩定的非同步模式、沒有 `getInputBuffer()`/`getOutputBuffer()`（API 21+），必須用 `getInputBuffers()` 與 buffer index。
- 很多 4.2 裝置只保證 H.264 Baseline / Level 3.1，最大 frame size 921600 畫素（1280×720）。
- 解碼器內部可能緩衝 6–10 幀，這是端到端延遲的主要來源。
- 不能依賴 AndroidX/WebRTC/ExoPlayer 等大依賴；本專案只用平臺 API，讓 APK 盡量小且能安裝在 4.2。

因此協議選擇 **TCP + H.264 Annex-B + 有界丟幀**，而不是 WebRTC：
- 優點：實作簡單、跨 Android/iOS 容易、無需 STUN/TURN、在 LAN 上可靠。
- 缺點：沒有內建擁塞控制/抗丟包；TCP 隊頭阻塞會增加延遲，所以用有界佇列 + 丟到下一 keyframe 控制。
- v1 先做穩畫面；v1.2 加入獨立 PCM 音訊（無精確 A/V sync），控制仍未實作。

## 2. Android 接收端

```
MainActivity (UI thread)
 ├─ SurfaceHolder.Callback ──► VideoDecoder.setSurface()
 ├─ ReceiverServer
 │   ├─ acceptThread ──► ClientHandler (one per sender)
 │   │     ├─ read HELLO, send WELCOME
 │   │     ├─ read VIDEO_CONFIG ──► VideoDecoder.configure()
 │   │     ├─ read VIDEO ────────► VideoDecoder.queueVideo()
 │   │     └─ read AUDIO_CONFIG/AUDIO ──► AudioPlayer
 │   └─ discoveryThread ──► UDP 47820 responder
 └─ VideoDecoder (dedicated thread)
       ├─ command queue (config/surface/video/reset)
       ├─ MediaCodec decoder ──► SurfaceView
       └─ size callbacks ──► MainActivity (AspectRatioLayout)
```

### 2.1 為什麼 decoder 要獨立執行緒

API 17 的 `MediaCodec` 必須在同一個執行緒上 `configure/start/dequeue/queue/release`；`Surface` 可能在任意時間被銷毀。`VideoDecoder` 用一個 command queue 把「換 Surface」「換 config」「塞 frame」序列化，避免 race。

### 2.2 解碼流程

1. `VIDEO_CONFIG` → `restartCodec()`：
   - `MediaFormat.createVideoFormat("video/avc", w, h)`
   - `csd-0` = SPS（Annex-B），`csd-1` = PPS
   - `configure(format, surface, null, 0)` → `start()`
   - `waitingKeyframe = true`
2. `VIDEO`：
   - 若在等 keyframe 且不是 keyframe，直接丟棄。
   - `dequeueInputBuffer(10ms)`；沒有 input buffer 就丟棄並重新等 keyframe。
   - `queueInputBuffer(... ptsUs ...)`，然後 drain output，`releaseOutputBuffer(index, true)` 直接 render。
3. 佇列滿（48 幀）：
   - 丟棄新 frame，設 `waitingKeyframe`；已排隊的 frame 仍是合法字首，解碼完後等下一個 IDR。
   - 不在 UI 執行緒做任何 codec 操作。

### 2.3 Surface / 比例

`AspectRatioLayout` 按視訊寬高比量測 SurfaceView，letterbox 居中。收到 `INFO_OUTPUT_FORMAT_CHANGED` 或 config 時更新比例。Surface 銷毀時 `setSurface(null)`，decoder 重建；下一個 keyframe 到達後恢復。

### 2.4 發現

`ReceiverServer` 同時開 UDP 47820：
- 收到 `LANCAST/1 DISCOVER` → 回 `LANCAST/1 OFFER <base64url(name)> <port> <w> <h>`。
- 使用 `WifiManager.MulticastLock` 提高部分裝置接收廣播的可靠性。
- 廣播失敗不影響手動 IP 連線。

## 3. Android 14 發送端

```
SenderActivity
 ├─ DiscoveryClient (UDP broadcast scan)
 ├─ MediaProjectionManager.createScreenCaptureIntent()
 └─ CaptureService (foreground, type=mediaProjection)
      ├─ StreamWriter.connect()  ── TCP HELLO/WELCOME
      ├─ MediaProjection.getMediaProjection()
      ├─ registerCallback()      ── Android 14 要求
      ├─ VirtualDisplay(AUTO_MIRROR) → Encoder Surface
      ├─ MediaCodec H.264 encoder (Baseline/Level 3.1)
      ├─ AudioPlaybackCapture → PCM16 (optional, API 29+)
      └─ drainEncoder()/AudioCapture → StreamWriter
```

### 3.1 Android 14 時序（關鍵）

Android 14 的要求：

1. Activity 先 `createScreenCaptureIntent()` 取得使用者授權。
2. 啟動 **foreground service**，manifest 宣告 `foregroundServiceType="mediaProjection"`，並有 `FOREGROUND_SERVICE_MEDIA_PROJECTION` 權限。
3. Service 呼叫 `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)`。
4. 之後才能 `MediaProjectionManager.getMediaProjection()`。
5. 在 `createVirtualDisplay()` 之前必須 `registerCallback()`。

本專案在 `CaptureService.onStartCommand()` 先 `startForegroundCompat()`，再在 capture thread 連線接收端、取得 projection、註冊 callback、建立 VirtualDisplay。

### 3.2 尺寸與位元速率

接收端在 `WELCOME` 回報 `maxDim` / `maxPixels`。發送端：

```
scale = min(1, maxDim / max(screenW, screenH),
               sqrt(maxPixels / (screenW * screenH)))
w = even(floor(screenW * scale))
h = even(floor(screenH * scale))
```

預設 `maxDim=1280`、`maxPixels=921600`，所以 1080×2400 手機會編成約 576×1280，符合 Level 3.1。位元速率 `w*h*4`，限制在 1.5–6 Mbps。

### 3.3 編碼器相容

- 首選 `AVCProfileBaseline` + `AVCLevel31`；若 `configure()` 拋異常，釋放並用預設 profile/level 重試。
- `KEY_I_FRAME_INTERVAL = 2` 秒，保證丟幀/重連後 2 秒內恢復。
- 若 encoder 沒有在 output format 提供 `csd-0/csd-1`，從第一個 IDR 的 Annex-B NAL 中提取 SPS/PPS，再發 config。
- `StreamWriter` 將 video/audio 分成兩個有界佇列；video 滿了清空並要求 sync frame，audio 滿了丟最舊的一塊，避免音訊被影片 keyframe 擠掉。

### 3.4 前景服務與通知

- 通知包含「停止」action，直接送 `ACTION_STOP` 給 service。
- `onDestroy`/`MediaProjection.Callback.onStop` 都會清理 VirtualDisplay、encoder、surface、socket。
- 螢幕旋轉目前不重建；見首頁限制。

## 4. iOS 26 發送端

```
LanCast App
 ├─ RPSystemBroadcastPickerView → 系統廣播選擇器
 └─ BroadcastUploadExtension (SampleHandler)
      ├─ processSampleBuffer(.video)
      ├─ H264Encoder (VideoToolbox, Baseline, realtime)
      │    ├─ AVCC → Annex-B
      │    └─ 提取 SPS/PPS → VIDEO_CONFIG
      └─ FrameSender (Network.framework NWConnection TCP)
           ├─ video/audio 分開的有界 queue
           ├─ AudioPCMConverter：ReplayKit audioApp → PCM16LE
           └─ HELLO → WELCOME(忽略) → CONFIG/VIDEO/AUDIO
```

### 4.1 為什麼用 ReplayKit 擴充功能

iOS 沒有公開 API 讓普通 App 在背景抓整個系統螢幕。系統級螢幕錄製的唯一穩定方案是 **ReplayKit Broadcast Upload Extension**。它由控制中心的「螢幕錄製」或 `RPSystemBroadcastPickerView` 啟動，離開 App 後仍持續執行。

### 4.2 記憶體

擴充功能有約 50 MB 上限：
- 不儲存整幀陣列；VideoToolbox 直接吃 `CVPixelBuffer`。
- 編碼輸出立即轉成 `Data` 交給 `FrameSender`，不保留歷史。
- `FrameSender.pending` 最多 8 幀；滿了清空等 IDR。
- 所有編碼/發送在 serial queue；不要在 `processSampleBuffer` 做同步重活。

### 4.3 本地網路權限

iOS 14+ 連 LAN 需要本地網路權限。ReplayKit 擴充功能不一定能自己彈出授權框，所以主 App 提供「測試接收端連線」：用 `NWConnection` 連一次接收端，讓系統在主 App 前景時彈出權限。使用前必須先點一次。

### 4.4 App Group

主 App 與擴充功能用 `group.com.lancast.screenlink` 共享接收端 IP/埠與狀態。兩個 target 的 entitlements 都必須包含同一個 group；Apple Developer 背景也要建立這個 group。

## 4.5 Windows 發送端

```
LanCastSender.exe (WinForms)
 ├─ TCP HELLO/WELCOME
 ├─ GDI CopyFromScreen → BGRA frames → ffmpeg stdin
 ├─ FFmpeg h264_mf (Windows Media Foundation, Baseline)
 │    └─ Annex-B + AUD → H264Parser → VIDEO_CONFIG/VIDEO
 └─ NAudio WasapiLoopbackCapture → PCM16 → AUDIO_CONFIG/AUDIO
```

- 使用 Windows 內建 Media Foundation H.264 encoder（`h264_mf`），避免把 libx264 直接連結進應用。
- GDI 擷取主螢幕，依 WELCOME 限制縮放；4K 螢幕可能低於 30 fps。
- WASAPI loopback 是系統播放混音，不是麥克風；發送端靜音不影響 receiver 音量。
- 影片與音訊由 `SenderEngine` 的兩個 callback 寫入同一個 TCP stream，使用 write lock 保證 frame 不交錯。
- 沒有精確 A/V sync；Windows 版本也不支援多螢幕/指定視窗。

## 5. 延遲預算（典型 LAN）

| 階段 | 典型 |
|---|---|
| 發送端擷取 + 編碼 | 20–50 ms |
| TCP 傳輸 | 5–30 ms |
| 接收端解碼 | 30–100 ms（新裝置） |
| 音訊緩衝 | 20–120 ms（無精確同步） |
| Android 4.2 解碼器內部緩衝 | 100–500 ms |
| 顯示 | 16–50 ms |

因此 4.2 上 300–800 ms 是合理預期；若裝置解碼器緩衝特別大，可能更差。應用層無法改變舊 decoder 的內部 buffer 數量。

## 6. 為什麼不用 WebRTC

- Android 4.2 上沒有官方 WebRTC 支援，舊版 libwebrtc 編譯/體積/ABI 都是負擔。
- 需要 STUN/TURN、ICE、DTLS-SRTP、擁塞控制，對「同一 LAN、單向視訊」是過度設計。
- 本專案用 TCP + 有界丟幀已能達到可接受的映象效果；未來若要音視訊同步/抗丟包，可加 UDP/RTP 模式。

## 7. 安全模型

- 無認證、無加密。
- 接收端接受任何能連到 47821 的 HELLO。
- 僅適用可信 LAN。若要在辦公室/公共網路使用，必須先加 TLS 或配對碼。
