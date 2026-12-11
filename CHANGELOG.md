# Changelog

## v1.3.2 — Receiver landscape toggle (2026-12-11)

- 接收端上方新增「橫向／直向」按鈕，可在投屏中直接把 Beam 2 畫面轉成橫向（800×480），適合 Windows／16:9 內容。
- 旋轉時使用 `configChanges` 不重建 Activity，接收服務與連線不會中斷；保留影片比例，Surface 重建後自動恢復。
- 方向選擇會記住，下次開啟接收端沿用。
- Android APK 版本 1.3.2（versionCode 5）。

## v1.3.1 — Windows A/V sync (2026-12-11)

- Windows 發送端新增「音訊延遲」設定（0–1500 ms，預設 500 ms），用來補償 Beam 2 的 H.264 解碼延遲。
- 修正 Windows 音訊 delay queue 只等待 100 ms 就送出的問題；現在會等待完整設定時間。
- 仍保留 Windows 1.0.0 的功能：主螢幕、WASAPI loopback、H.264 `h264_mf`、PCM16。

## v1.3.0 — Windows sender (2026-12-11)

- 新增 Windows 10/11 發送端（WinForms），免安裝 ZIP。
- Windows 擷取主螢幕，FFmpeg `h264_mf`（Windows Media Foundation）編碼 H.264 Baseline。
- Windows 以 NAudio WASAPI loopback 擷取系統播放音訊，經 LanCast PCM16 協議發送。
- 新增 Windows 建置腳本、NAudio/FFmpeg 第三方授權說明。
- Android APK 版本同步為 1.3.0（versionCode 4）；接收協議不變。

## v1.2.0 — Independent audio (2026-12-11)

- 新增獨立音訊：Android 14 以 `AudioPlaybackCapture` 擷取其他 App 播放音訊，iOS 以 ReplayKit `audioApp` 擷取。
- 音訊以 PCM16LE（44.1/48 kHz、mono/stereo）經 TCP 發送，Beam 2 用 `AudioTrack` 直接播放，不需要 AAC 解碼器。
- 發送端與接收端音量獨立；發送端靜音時，接收端仍可輸出已擷取的音訊（依 App/裝置 playback capture 政策）。
- Android 開始投屏時請求 `RECORD_AUDIO`；拒絕仍可只投畫面。
- 新增 `AUDIO_CONFIG`/`AUDIO` 協議、video/audio 分離佇列、音訊測試文檔。
- 版本號 1.2.0（versionCode 3）。

## v1.1.0 — Samsung Galaxy Beam 2 Edition (2026-12-11)

- 重新設計 Android 接收端與發送端介面：沉浸式狀態列、自動隱藏控制卡、步驟進度、裝置卡片、狀態卡。
- 新增內置「使用說明」頁：Android 14 三步驟、iPhone 步驟、連線檢查、常見問題、小技巧。
- 新增 Samsung Galaxy Beam 2（SM-G3858）品牌標示、專屬說明文件與投影設定建議。
- 接收端按實際螢幕回報 `maxDim` / `maxPixels`；Beam 2 為 800 / 384000，降低發送端編碼與 Beam 2 解碼負擔。
- 新增 GitHub Actions Android CI。
- 版本號 1.1.0（versionCode 2）。

## v1.0.0 (2026-12-11)

- Android 4.2 接收端：UDP 發現、TCP H.264 Annex-B、MediaCodec 解碼、SurfaceView 顯示。
- Android 14 發送端：MediaProjection + MediaCodec 編碼、前台服務、有界丟幀。
- iOS 26 發送端：ReplayKit Broadcast Upload Extension + VideoToolbox 編碼。
- 共享協議、Java 協議自測、PC probe receiver、建置與測試文件。
