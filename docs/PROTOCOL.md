# LanCast Protocol v1

LanCast 只做一件事：把發送端螢幕的 H.264 Annex-B 碼流，透過局域網 TCP 送到 Android 4.2 接收端解碼顯示。協議刻意保持簡單，方便在 API 17 上實作，也方便日後加音訊/控制通道。

## 1. 埠

| 用途 | 協議 | 埠 |
|---|---|---|
| 接收端發現 | UDP broadcast | `47820` |
| 視訊流 | TCP | `47821` |

所有整數均為 **big-endian**。

## 2. TCP 幀格式

```
+----------------+----------+---------------------+
| payloadLength  | type     | payload             |
| 4 bytes uint32 | 1 byte   | payloadLength bytes |
+----------------+----------+---------------------+
```

- `payloadLength` 只計算 payload，不包含 4 位元組長度和 1 位元組 type。
- 最大 payload：8 MiB（`8 * 1024 * 1024`）。
- 接收端收到非法長度/型別應斷開連線。

### 2.1 型別

| type | 名稱 | 方向 | payload |
|---:|---|---|---|
| 1 | `HELLO` | sender → receiver | UTF-8 JSON |
| 2 | `WELCOME` | receiver → sender | UTF-8 JSON |
| 3 | `VIDEO_CONFIG` | sender → receiver | 二進位制，見 4 |
| 4 | `VIDEO` | sender → receiver | 二進位制，見 5 |
| 5 | `BYE` | 雙向 | UTF-8 JSON，可選 |
| 16 | `AUDIO_CONFIG` | sender → receiver | 二進位制，見 6.1 |
| 17 | `AUDIO` | sender → receiver | 二進位制，見 6.2 |

## 3. 握手

### 3.1 HELLO

TCP 連線建立後，發送端必須先發 `HELLO`：

```json
{"v":1,"name":"Pixel 8","codec":"avc"}
```

| 欄位 | 型別 | 說明 |
|---|---|---|
| `v` | int | 協議版本，目前為 1 |
| `name` | string | 裝置名，用於接收端 UI |
| `codec` | string | 目前固定 `"avc"` |

### 3.2 WELCOME

接收端回覆：

```json
{
  "v": 1,
  "name": "Galaxy Beam 2",
  "screenW": 480,
  "screenH": 800,
  "maxDim": 800,
  "maxPixels": 384000,
  "fps": 30
}
```

| 欄位 | 說明 |
|---|---|
| `screenW/screenH` | 接收端顯示尺寸，僅供除錯/UI |
| `maxDim` | 發送端畫面長邊上限；v1 上限 1280，接收端可按實際螢幕回報更低值（Beam 2 為 800） |
| `maxPixels` | 發送端畫面總畫素上限；v1 上限 921600（1280×720，H.264 Level 3.1 上限）；Beam 2 回報 384000（480×800） |
| `fps` | 建議幀率 |

發送端應保持寬高比，將畫面縮放到 `maxDim` 與 `maxPixels` 之內，並將寬高取偶數。較小的 `maxPixels` 可明顯降低舊裝置（例如 Beam 2）的解碼負擔。

## 4. 視訊配置（type 3）

```
+---------+---------+----------+--------+----------+--------+
| width   | height  | csd0Len  | csd0   | csd1Len  | csd1   |
| 4 bytes | 4 bytes | 4 bytes  | N bytes| 4 bytes  | M bytes|
+---------+---------+----------+--------+----------+--------+
```

- `csd0`：H.264 SPS，Annex-B，帶 `00 00 00 01` start code。
- `csd1`：H.264 PPS，Annex-B，帶 start code。
- 發送端必須在 **第一個 VIDEO 之前** 發送 `VIDEO_CONFIG`。
- 解析度/編碼參數變化時，必須先發新的 `VIDEO_CONFIG`，再發 IDR。
- 接收端收到新的 `VIDEO_CONFIG` 後應重建 MediaCodec decoder。

### 為什麼用 Annex-B

Android MediaCodec 對 H.264 的輸入格式在不同廠商上有差異，但 Annex-B start code 是最通用的形式。Android 發送端 MediaCodec 預設輸出 Annex-B；iOS VideoToolbox 輸出 AVCC（4-byte length prefix），iOS 端在發送前轉換為 Annex-B。

## 5. 視訊幀（type 4）

```
+------------+--------+-------------------+
| ptsUs      | flags  | annexB access unit|
| 8 bytes    | 1 byte | N bytes           |
+------------+--------+-------------------+
```

- `ptsUs`：64-bit signed/unsigned presentation timestamp，單位微秒；接收端直接傳給 `MediaCodec.queueInputBuffer`。
- `flags`：bit 0 = 1 表示 keyframe（IDR）；其他 bit 保留。
- `annexB`：一個完整的 access unit，可包含多個 NAL（SPS/PPS/SEI/IDR/slice），以 start code 分隔。

### 5.1 丟幀規則

TCP 保證順序，但發送端仍應使用有界佇列：

- 佇列滿時，清空待發送佇列，丟棄直到下一個 keyframe。
- 接收端在 decoder 來不及處理時，也應丟棄非 keyframe，直到下一個 keyframe。
- 發送端應每 1–2 秒產生一個 IDR（MediaCodec `KEY_I_FRAME_INTERVAL` / VideoToolbox `MaxKeyFrameIntervalDuration`）。

這樣可以避免「延遲越積越大」，代價是網路擁塞時短暫凍結/破圖。

## 6. 音訊（可選）

v1 使用**未壓縮 PCM16LE**：Android 4.2 可直接用 `AudioTrack` 播放，不需要 AAC 解碼器，避免舊機 codec 差異。代價是頻寬較高。

### 6.1 AUDIO_CONFIG（type 16）

```
+------------+----------+----------+
| sampleRate | channels | encoding |
| 4 bytes    | 4 bytes  | 4 bytes  |
+------------+----------+----------+
```

- `sampleRate`：8000–48000 Hz；目前發送端用 44100 或 48000。
- `channels`：1（mono）或 2（stereo）。
- `encoding`：`1` = interleaved PCM16 little-endian。
- 必須在第一個 `AUDIO` 之前發送。格式改變時要重發。

### 6.2 AUDIO（type 17）

```
+----------+---------------------------+
| ptsUs    | PCM16LE bytes             |
| 8 bytes  | N bytes                   |
+----------+---------------------------+
```

- `ptsUs`：microseconds，主要供除錯/未來 A/V sync。
- 一個 frame 通常是 10–40 ms 的音訊；建議 20 ms。
- 44.1 kHz stereo 的位元率約 1.41 Mbps；mono 約 705 kbps。

### 6.3 發送端音訊來源

- **Android 14**：`AudioPlaybackCapture`（Android 10+）擷取其他 App 的 media/game 播放音訊，需要 `RECORD_AUDIO`。這不是麥克風。
- **iOS 26**：ReplayKit 的 `audioApp` sample buffer，轉成 PCM16LE 後發送。
- 部分 App 會以 `allowAudioPlaybackCapture=false` 禁止被擷取；這不是協議錯誤，發送端仍可只送畫面。

### 6.4 靜音與音量

- 發送端靜音（媒體音量 0）**不應**影響 playback capture；Android 的播放擷取通常在喇叭音量 stage 之前，接收端用自己的音量播放。
- 實際行為仍依 App、OEM 音訊政策與 iOS ReplayKit 實作；請以實機測試為準。
- **接收端音量是獨立的**：Beam 2 必須開啟音量，否則不會出聲。
- v1 沒有 A/V sync 控制；舊解碼器會讓畫面晚於聲音，這是已知限制。

## 7. UDP 發現

發送端向 `255.255.255.255:47820`（以及各網絡卡的廣播地址）發送 ASCII：

```
LANCAST/1 DISCOVER
```

接收端回覆（unicast 到來源 IP/埠）：

```
LANCAST/1 OFFER <base64url(name)> <tcpPort> <screenW> <screenH>
```

- `base64url(name)`：UTF-8 裝置名，URL-safe Base64，無 padding。
- 例：`LANCAST/1 OFFER R2FsYXh5IEJlYW0gMg 47821 480 800`
- 發送端以「來源 IP + tcpPort」去重。
- 廣播可能被路由器/防火牆阻擋；UI 必須保留手動輸入 IP。

## 8. 錯誤與關閉

- 任何一方可發 `BYE`，payload 例如 `{"reason":"user_stop"}`，然後關閉 TCP。
- 接收端每次只服務一個發送端；新連線會替換舊連線。
- 接收端 20 秒收不到任何 TCP 幀會斷開（正常碼流 30 fps，不會觸發）。

## 9. 版本與相容

- `v` 不匹配時，接收端可回 `WELCOME` 後關閉，或直接關閉。
- v1 不含音訊、控制、加密。
- 未來可在 `HELLO`/`WELCOME` 增加可選欄位；舊端應忽略未知 JSON 欄位。
- 預留 type：

| type | 用途 |
|---:|---|
| 16 | `AUDIO_CONFIG`（v1 已實作） |
| 17 | `AUDIO`（v1 已實作） |
| 32 | `CONTROL`（未實作） |

## 10. 安全提醒

協議沒有認證、沒有加密，任何能連到 47821 的裝置都可以發送畫面，任何能嗅探 LAN 的裝置都可以看到碼流。僅在可信局域網使用。
