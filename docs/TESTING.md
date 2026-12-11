# 測試計劃

本檔案是 MVP 的真機驗收清單。Android 4.2 的硬體差異很大，請至少準備一臺目標 4.2 裝置、一臺 Android 14 手機、一臺 iOS 26 iPhone。

## 0. 測試前準備

- 三臺裝置連同一個 Wi-Fi / LAN；關閉路由器「AP 隔離 / Client Isolation」。
- 確認 PC 防火牆不阻擋 UDP 47820 / TCP 47821（若用 PC probe）。
- Android 4.2 接收端保持 LanCast 前景、螢幕常亮。
- iOS 先在主 App 點「測試接收端連線」，允許「本地網路」權限。

## 1. 建置與安裝

```powershell
cd lancast\android
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

或使用現成 APK：

```powershell
adb install -r ..\dist\lancast-debug.apk
```

檢視日誌：

```powershell
adb logcat -s LanCastReceiver LanCastDecoder LanCastCapture LanCastWriter LanCastDiscovery
```

## 2. 接收端單獨測試

| # | 步驟 | 預期 |
|---|---|---|
| R1 | 4.2 開啟 LanCast | 顯示本機 IP:47821，狀態「等待發送端連線」 |
| R1b | 在 Beam 2 上連線 | WELCOME 的 `maxDim=800`、`maxPixels=384000`；發送端編碼尺寸不超過 480×800 等級 |
| R2 | 在 PC 執行 `python tools/probe_receiver.py` 的相反：用 `nc` 連 47821 | 連線被接受；不崩潰 |
| R3 | 旋轉 4.2 螢幕 | `configChanges` 不重建 Activity；伺服器不中斷，畫面保持比例 |
| R4 | 按 Home 再回來 | 重新監聽，IP 仍正確 |
| R5 | 用另一臺手機 ping 4.2 IP | 可通 |
| R6 | 按右上「橫向」 | 轉成 800×480 橫向；連線與解碼不中斷 |
| R7 | 再按「直向」 | 回到 480×800；必要時等 1–2 秒 keyframe |

## 3. Android 14 發送端

| # | 步驟 | 預期 |
|---|---|---|
| A1 | 發送端開啟 LanCast → 從此裝置發送 | 顯示 IP/埠/搜尋按鈕 |
| A2 | 點搜尋 | 數秒內列出 4.2 裝置名；點選自動填 IP |
| A3 | 手動輸入錯誤 IP → 開始投屏 | 5 秒內顯示連線失敗，服務停止，可重試 |
| A4 | 輸入正確 IP → 開始投屏 | 系統彈出螢幕錄製授權 |
| A5 | 允許授權 | 通知欄出現「LanCast 局域網投屏」；4.2 出現畫面 |
| A6 | 等 10 秒 | 畫面持續更新；logcat 有 first frame / 無連續錯誤 |
| A7 | 在發送端開啟設定/瀏覽器 | 4.2 同步顯示 |
| A8 | 點通知「停止」 | 兩端回到等待/可重試狀態；encoder/projection 釋放 |
| A9 | 再次開始投屏 | 可正常重新授權並連線（Android 14 每次都要重新授權） |
| A10 | 投屏中關閉 4.2 Wi-Fi | 發送端顯示錯誤/停止；恢復 Wi-Fi 後可重連 |
| A11 | 投屏中按發送端 Home | 前景服務繼續，4.2 仍有畫面 |

## 4. iOS 26 發送端

| # | 步驟 | 預期 |
|---|---|---|
| I1 | 主 App 填 IP → 測試連線 | 顯示「連線成功，接收端線上」；首次彈出本地網路權限 |
| I2 | 點開始系統螢幕錄製 | 彈出系統廣播選擇器，列出 LanCast Broadcast |
| I3 | 選擇擴充功能 → 開始直播 | 4.2 出現 iPhone 畫面 |
| I4 | 回到桌面/開啟其他 App | 畫面繼續（ReplayKit 背景廣播） |
| I5 | 控制中心停止螢幕錄製 | 擴充功能結束；4.2 回到等待 |
| I6 | 再次開始 | 可重連；若失敗，等 2 秒或重啟廣播 |
| I7 | 豎屏/橫屏切換 | 可能短暫中斷/重建；不崩潰 |
| I8 | 飛航模式後恢復 Wi-Fi | 擴充功能自動重連（1.5 秒重試） |

### 4.5 Windows 發送端

| # | 步驟 | 預期 |
|---|---|---|
| W1 | 解壓 `LanCastSender-win64.zip`，執行 `LanCastSender.exe` | 視窗正常開啟，無缺少 DLL |
| W2 | 輸入 Beam 2 IP，按「開始投屏」 | 連線成功，Beam 2 出現 Windows 桌面 |
| W3 | 播放 Windows 音樂/影片，勾選系統音訊 | Beam 2 出聲；Windows 靜音不影響接收端音量 |
| W4 | 取消勾選系統音訊 | 只有畫面，無音訊 |
| W5 | 4K 螢幕 / 多螢幕 | 只投主螢幕；幀率可能下降 |
| W6 | Windows 防火牆詢問 | 允許私人網路後可連線 |
| W7 | 按停止/關閉視窗 | ffmpeg 程序結束，連線關閉 |

> Windows 需要 `ffmpeg.exe` 含 `h264_mf`，且 `NAudio.dll` 與 EXE 同資料夾。

## 5. 內置使用說明

| # | 步驟 | 預期 |
|---|---|---|
| H1 | 接收端按右上「說明」 | 打開使用說明頁，可滾動閱讀 |
| H2 | 接收端首次啟動點「第一次使用？」 | 打開說明頁；返回後提示不再顯示 |
| H3 | 發送端按右上「說明」或底部「第一次使用？」卡片 | 打開同一說明頁 |
| H4 | 說明頁按返回或底部「返回」 | 回到原畫面，投屏狀態不中斷 |
| H5 | 在小螢幕/4.2 設備上滾動說明頁 | 不卡頓、不崩潰、文字不重疊 |

## 6. 音訊測試

| # | 步驟 | 預期 |
|---|---|---|
| A1 | Android 14 開始投屏 | 系統依序要求「錄音」與「錄製或投射螢幕」 |
| A2 | 在發送端播放 YouTube/音樂，將發送端媒體音量設為 0 | Beam 2 仍有聲音（實際依 App 是否允許 playback capture） |
| A3 | 調整 Beam 2 音量 | 接收端音量獨立變化；發送端靜音不影響 |
| A4 | 播放禁止被擷取的 App（例如部分 DRM/通話） | 只有畫面、沒有聲音；不崩潰 |
| A5 | 拒絕「錄音」權限 | 仍可只投畫面 |
| A6 | 連續播放 10 分鐘 | 音訊不中斷、不爆音；延遲可接受 |
| A7 | iOS ReplayKit 廣播 | `audioApp` 有音訊時 Beam 2 出聲；麥克風不被使用 |
| A8 | 停止/重連 | 音訊停止，重新開始後恢復 |

> v1 沒有精確 A/V sync；Beam 2 解碼慢時聲音可能領先畫面，屬已知限制。

## 7. 延遲與畫質

- 用手機秒錶/網頁計時器同時出現在發送端與接收端，拍照計算差值。
- 目標：
  - 新 Android 接收端：< 250 ms。
  - Android 4.2：< 800 ms（硬體解碼器緩衝而定）。
- 若延遲持續增長：檢查 `StreamWriter` 是否滿佇列、Wi-Fi 是否擁塞、接收端解碼是否報錯。
- 若破圖：確認 config 在 IDR 前發送、SPS/PPS 正確、接收端沒有在中途丟 P 幀後繼續解碼（本實作會等 keyframe）。

## 8. 協議自測

不需要裝置，驗證幀格式與 config 編解碼：

```powershell
cd lancast
Set-ExecutionPolicy -Scope Process Bypass
.\scripts\protocol-selftest.ps1
```

預期輸出 `ALL PROTOCOL TESTS PASSED`。

## 9. PC 探針（可選）

在 PC 上模擬接收端，方便在沒有 4.2 裝置時驗證 Android/iOS 發送端：

```powershell
python tools\probe_receiver.py --out capture.h264
```

- 會自動回應 UDP 發現，監聽 TCP 47821。
- 發送端手動輸入 PC IP 即可。
- 結束後可用 ffplay 播放捕獲的 Annex-B 碼流：

```powershell
ffplay -f h264 capture.h264
```

## 10. 故障排查

| 現象 | 可能原因 | 處理 |
|---|---|---|
| 搜尋不到 | 廣播被路由器阻擋 / AP 隔離 | 手動輸入 IP；關閉 AP isolation |
| 連線被拒絕 | 接收端未啟動/埠被佔 | 重啟接收端；檢查 47821 |
| 連線成功但黑屏 | 沒收到 config / 非 keyframe | logcat 看 VIDEO_CONFIG、first frame；等 2 秒 |
| 立即破圖後恢復 | 丟幀後解碼器參考幀缺失 | 正常，等 IDR；檢查網路 |
| 4.2 解碼失敗 | 解析度/level 超限、profile 不支援 | 確認 ≤1280×720/921600；發送端用 Baseline |
| Android 14 一啟動就停 | 前景服務型別/權限缺失 | 確認 manifest 與 `FOREGROUND_SERVICE_MEDIA_PROJECTION` |
| iOS 擴充功能連不上 | 本地網路權限未授權 | 主 App 先測試連線；設定→隱私→本地網路 |
| iOS 擴充功能被殺 | 記憶體超 50MB | 降低解析度/位元速率；確認沒有保留大 buffer |
| 畫面比例錯誤 | 未收到 output format | 重啟接收端；確認 config 寬高 |

## 11. 驗收標準

- Android 4.2 能連續接收 Android 14 畫面 ≥10 分鐘，無崩潰。
- Android 4.2 能連續接收 iOS 26 畫面 ≥10 分鐘，無擴充功能被系統殺。
- 斷線後兩端都能回到可重試狀態。
- 延遲在目標範圍內；無持續累積延遲。
- APK 可安裝在 API 17；發送端在 Android 14 正常授權/前景服務。
- iOS 擴充功能在 iOS 26 可從控制中心/選擇器啟動並背景執行。
