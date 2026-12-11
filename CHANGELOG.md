# Changelog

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
