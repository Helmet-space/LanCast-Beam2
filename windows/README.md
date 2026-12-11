# LanCast Beam2 — Windows 發送端

把 Windows 10/11 的螢幕與系統播放音訊，投到同一局域網的 **Samsung Galaxy Beam 2**。

## 執行需求

- Windows 10 / 11（x64）
- .NET Framework 4.8（Windows 10/11 內建）
- `LanCastSender.exe` 同資料夾需要：
  - `ffmpeg.exe`（含 `h264_mf` Media Foundation H.264 編碼器）
  - `NAudio.dll`（WASAPI loopback 音訊擷取）
- Beam 2 已開啟 LanCast 接收頁面，兩端在同一 Wi-Fi / 局域網

## 使用

1. 在 Beam 2 記下顯示的 `IP:47821`。
2. 執行 `LanCastSender.exe`。
3. 輸入 Beam 2 IP，確認連接埠 `47821`。
4. 可勾選「轉發 Windows 系統音訊」；「音訊延遲」預設 500 ms，若聲音比畫面快就調高，聲音比畫面慢就調低。
5. 按「開始投屏」。第一次 Windows 防火牆可能會詢問，請允許私人網路。
6. 停止：按「停止」或關閉視窗。

Windows 發送端會：

- 擷取主螢幕，依接收端 `WELCOME` 的 `maxDim` / `maxPixels` 縮放
- 用 FFmpeg `h264_mf`（Windows Media Foundation）編碼 H.264 Baseline
- 用 WASAPI loopback 擷取預設播放裝置的系統音訊
- 以 LanCast v1 協議經 TCP 47821 發送 video + PCM16 audio

## 建置

```powershell
cd windows
Set-ExecutionPolicy -Scope Process Bypass
.\build.ps1
```

建置腳本會：

- 尋找 `%WINDIR%\Microsoft.NET\Framework64\v4.0.30319\csc.exe`
- 下載 NAudio 1.10（若 `lib\NAudio.dll` 不存在）
- 下載 FFmpeg essentials build（若 `tools\ffmpeg.exe` 不存在）
- 編譯 `src\*.cs` 到 `build\LanCastSender.exe`
- 可選輸出 `..\dist\LanCastSender-win64.zip`

如果已有檔案：

```powershell
.\build.ps1 -NAudioDll "C:\path\NAudio.dll" -FfmpegExe "C:\path\ffmpeg.exe"
```

## 已知限制

- 只擷取 **主螢幕**；多螢幕/指定視窗尚未支援。
- 使用 GDI `CopyFromScreen`，4K 全螢幕時幀率可能低於 30 fps。
- `h264_mf` 需要 Windows Media Foundation H.264 encoder；少數精簡版 Windows 可能沒有。若啟動失敗，可改用含 `h264_mf` 的 FFmpeg build。
- 音訊是 **系統播放 loopback**，不是麥克風；通話/DRM 音訊可能不會被 WASAPI loopback 取得。
- 發送端靜音或音量 0 不會直接讓接收端靜音；Beam 2 音量仍需開啟。
- v1 沒有精確 A/V sync；Windows 版提供 0–1500 ms 音訊延遲滑桿，預設 500 ms，可依 Beam 2 實際延遲微調。
- 執行檔未做程式碼簽章，Windows SmartScreen 可能顯示警告；可選「更多資訊 → 仍要執行」。
- 防火牆需允許 `LanCastSender.exe` 的私人網路 TCP 連線（只主動連出，通常不需要 inbound 規則）。

## 授權

LanCast 源碼為 MIT。Windows 套件包含第三方元件：

- NAudio（MIT）
- FFmpeg（依 build 的 GPL/LGPL 授權）

詳見 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
