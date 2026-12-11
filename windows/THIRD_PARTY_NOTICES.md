# Third-party notices — Windows sender

The LanCast source code is licensed under the MIT License (see ../LICENSE).
The Windows release ZIP also contains third-party binaries:

## NAudio 1.10.0

- Project: https://github.com/naudio/NAudio
- License: MIT
- Copyright: Mark Heath and contributors
- File: `NAudio.dll`

## FFmpeg 7.1.1 essentials build

- Project: https://ffmpeg.org/
- Binaries: https://github.com/GyanD/codexffmpeg/releases
- License: the distributed FFmpeg build's own license (typically GPLv3 because it
  includes GPL components). FFmpeg is a separate executable invoked by LanCastSender.
- File: `ffmpeg.exe`
- Source code: https://ffmpeg.org/download.html and the build recipe at
  https://github.com/GyanD/codexffmpeg
- If you redistribute the Windows ZIP, keep this notice and comply with the
  FFmpeg/NAudio licenses. If you prefer a different FFmpeg build, replace
  `ffmpeg.exe` with one that includes the `h264_mf` encoder.

LanCastSender invokes FFmpeg as a separate process and does not link FFmpeg
libraries into the application.
