# Samsung Galaxy Beam 2（SM-G3858）使用指南

> 本專案是獨立社群工具，**不是 Samsung 官方產品**，與 Samsung 無隸屬、贊助或背書關係。Samsung、Galaxy Beam 是其權利人的商標。

## 1. 為什麼選 Beam 2

Samsung Galaxy Beam 2 是 2014 年中國移動推出的投影手機，最大特色是機身內建 WVGA 投影機。它的螢幕與系統規格以今天的標準很舊，但作為一個「固定顯示器 / 第二螢幕」仍然有價值：

| 項目 | 規格 |
|---|---|
| 型號 | SM-G3858 |
| 螢幕 | 4.66 吋 TFT，480 × 800（WVGA） |
| 系統 | Android 4.2.2 Jelly Bean |
| 處理器 | 1.2 GHz 四核心 |
| RAM | 1 GB |
| 投影機 | 內建 WVGA（800 × 480）投影 |
| 網路 | Wi-Fi / 中國移動 3G（依版本） |

LanCast 讓 Android 14 或 iPhone 26 的畫面，經同一個 Wi-Fi 投到 Beam 2，再由 Beam 2 的投影機放大到牆上。適合：

- 看簡報、PDF、網頁
- 車用/桌面第二螢幕
- 監控畫面、相機預覽
- 照片/影片展示（v1.2 起支援 PCM 音訊）

## 2. 安裝

1. 從 GitHub Releases 下載 `lancast-debug.apk`。
2. 在 Beam 2 允許「未知來源」安裝。
3. 用 USB 或檔案管理器把 APK 傳到 Beam 2。
4. 安裝後打開 **LanCast Beam2**。

```powershell
adb install -r lancast-debug.apk
```

> Android 4.2 的 adb 驅動較舊；若 Windows 認不到裝置，先安裝 Samsung USB Driver 或使用無線 adb（若 ROM 支援）。

## 3. Beam 2 接收端設定

1. 讓 Beam 2 與發送端連上**同一個 Wi-Fi / 局域網**。
2. 打開 LanCast，保持畫面在前景；App 會自動保持螢幕常亮。
3. 記下畫面顯示的 `192.168.x.x:47821`。
4. 若搜尋不到，直接在發送端手動輸入這個 IP。
5. 建議關閉 Beam 2 的省電模式、背景 App，並插上充電器（投影機耗電）。

LanCast 會按 Beam 2 的 480×800 螢幕回報：

- `maxDim = 800`
- `maxPixels = 384000`

發送端會自動把畫面縮到這個範圍，降低 Beam 2 的解碼負擔，避免直接解 720p/1080p 造成卡頓。

## 4. 投影技巧

- Beam 2 的投影機是 **800×480 橫向**；畫面比例與手機不同時，LanCast 會等比例 letterbox，兩側可能出現黑邊。
- 看簡報/橫向內容時，按接收端上方的「橫向」按鈕；Beam 2 會轉成 800×480，無需重新連線。
- 投影距離與環境光會直接影響亮度；Beam 2 的投影機適合較暗的室內。
- 把手機/Beam 2 靠近路由器，優先使用 2.4 GHz（Beam 2 不支援 5 GHz）；避開擁擠的 Wi-Fi 頻道。
- 第一次使用先播放靜態畫面測試對焦與梯形校正，再開始正式投屏。

## 5. 效能建議

| 設定 | 建議 |
|---|---|
| 解析度 | 由 App 自動限制在 480×800 等級 |
| 幀率 | 30 fps |
| 視訊位元率 | 約 1.5–3 Mbps |
| 音訊 | PCM16 44.1 kHz stereo，約 1.41 Mbps |
| 距離 | 發送端與 Beam 2 盡量靠近路由器 |
| 背景程式 | 關閉 Beam 2 上不必要的 App |
| 電源 | 插電使用，關閉省電模式 |

Beam 2 只有 1 GB RAM，MediaCodec 解碼器也可能緩衝數幀；300–800 ms 延遲屬正常。若畫面持續卡頓：

1. 降低發送端解析度（App 會自動按螢幕上限處理）。
2. 關閉其他佔用 Wi-Fi 的裝置。
3. 重啟 Beam 2 後再開 LanCast。
4. 確認路由器沒有開啟 AP 隔離。

## 6. 已知限制

- 音訊只包含發送端允許 playback capture 的 App 音訊；通話/DRM 音訊不會被擷取。
- v1 沒有精確 A/V sync；Beam 2 解碼較慢時聲音可能領先畫面。
- 發送端靜音不影響接收端音量；請把 Beam 2 音量調高。
- 無反向觸控；Beam 2 只作為顯示端。
- 無加密/認證；僅適用可信 LAN。
- 不支援 HEVC；使用 H.264 Baseline / Level 3.1。
- 發送端旋轉後請停止並重新開始投屏。
- iOS 發送端需要在 macOS 上用 Xcode 簽名建置 ReplayKit 擴展，詳見 [ios/README.md](../ios/README.md)。

## 7. 驗收清單

- [ ] Beam 2 可安裝 APK，啟動不閃退
- [ ] 接收端顯示 IP:47821
- [ ] Android 14 可搜尋或手動連線
- [ ] 允許錄屏後 Beam 2 出現畫面
- [ ] 投影機對焦/梯形校正正常
- [ ] 連續播放 10 分鐘不閃退
- [ ] 停止投屏後兩端可重新連線
- [ ] iOS 26 可透過 ReplayKit 擴展連線

## 8. 規格參考

- [GSMArena: Samsung Galaxy Beam 2](https://www.gsmarena.com/samsung_galaxy_beam_2-6328.php)
- [SamMobile: Galaxy Beam 2 firmware / Android 4.2.2](https://www.sammobile.com/samsung/galaxy-beam-2/firmware/SM-G3858/CHM/download/G3858ZMUANI1/36821/)
- [Samsung Magazine: Galaxy Beam 2 official](https://samsungmagazine.eu/en/2014/04/24/samsung-galaxy-beam-2-je-oficialny/)
