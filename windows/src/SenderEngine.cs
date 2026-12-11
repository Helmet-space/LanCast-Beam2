using System;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using System.Threading;
using System.Windows.Forms;

namespace LanCastSender
{
    public sealed class SenderEngine
    {
        public event Action<string> OnLog;
        public event Action<string> OnState;

        private volatile bool running;
        private TcpClient client;
        private NetworkStream stream;
        private readonly object writeLock = new object();

        private Process ffmpeg;
        private Stream ffmpegInput;
        private Stream ffmpegOutput;
        private Thread worker;
        private Thread screenThread;
        private Thread readThread;
        private Thread errorThread;
        private H264Parser parser;
        private LoopbackAudioCapture audioCapture;
        private BlockingCollection<AudioPacket> audioQueue;
        private Thread audioThread;
        private int audioDelayMs = 500;
        private int targetWidth;
        private int targetHeight;
        private bool audioEnabled;
        private int videoBitrate;

        public void Start(string host, int port, bool audio, int delayMs)
        {
            if (running) return;
            running = true;
            audioEnabled = audio;
            audioDelayMs = Math.Max(0, Math.Min(1500, delayMs));
            worker = new Thread(delegate() { Run(host, port); });
            worker.IsBackground = true;
            worker.Name = "LanCastSender";
            worker.Start();
        }

        public void Stop()
        {
            running = false;
            CloseNetwork();
            CloseFfmpeg();
            if (audioCapture != null)
            {
                audioCapture.Stop();
                audioCapture = null;
            }
            CancelAudioQueue();
        }

        private void Run(string host, int port)
        {
            bool failed = false;
            try
            {
                State("connecting");
                client = new TcpClient();
                client.NoDelay = true;
                client.Connect(host, port);
                stream = client.GetStream();
                WriteHello();

                LanCastProtocol.Frame welcome = LanCastProtocol.ReadFrame(stream);
                if (welcome.Type != LanCastProtocol.TypeWelcome)
                    throw new IOException("Expected WELCOME, got " + welcome.Type);
                string json = System.Text.Encoding.UTF8.GetString(welcome.Payload);
                int maxDim = ReadJsonInt(json, "maxDim", 1280);
                int maxPixels = ReadJsonInt(json, "maxPixels", 921600);
                Log("Receiver: " + json);

                Rectangle bounds = Screen.PrimaryScreen.Bounds;
                int[] size = FitSize(bounds.Width, bounds.Height, maxDim, maxPixels);
                targetWidth = size[0];
                targetHeight = size[1];
                videoBitrate = Math.Min(4000, Math.Max(1200,
                    (targetWidth * targetHeight * 3) / 1000));
                Log("Capture: " + bounds.Width + "x" + bounds.Height + " -> "
                    + targetWidth + "x" + targetHeight + " @ " + videoBitrate + " kbps");

                StartFfmpeg();
                StartAudio();

                screenThread = new Thread(CaptureLoop);
                screenThread.IsBackground = true;
                screenThread.Name = "LanCastScreen";
                screenThread.Start();

                readThread = new Thread(ReadFfmpegLoop);
                readThread.IsBackground = true;
                readThread.Name = "LanCastH264";
                readThread.Start();

                State("streaming");
                while (running)
                {
                    Thread.Sleep(150);
                }
            }
            catch (Exception ex)
            {
                failed = true;
                Log("Error: " + ex.Message);
                State("error");
            }
            finally
            {
                running = false;
                CloseFfmpeg();
                CloseNetwork();
                if (audioCapture != null)
                {
                    audioCapture.Stop();
                    audioCapture = null;
                }
                CancelAudioQueue();
                if (!failed) State("stopped");
            }
        }

        private void WriteHello()
        {
            string json = "{\"v\":1,\"name\":" + LanCastProtocol.Quote(Environment.MachineName)
                + ",\"codec\":\"avc\"}";
            lock (writeLock)
            {
                LanCastProtocol.WriteFrame(stream, LanCastProtocol.TypeHello,
                    System.Text.Encoding.UTF8.GetBytes(json));
            }
        }

        private void StartFfmpeg()
        {
            string ffmpegPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "ffmpeg.exe");
            if (!File.Exists(ffmpegPath))
                throw new FileNotFoundException("找不到 ffmpeg.exe，請確認它與 LanCastSender.exe 在同一資料夾。", ffmpegPath);

            // h264_mf uses the Windows Media Foundation encoder: no GPL x264 binary,
            // baseline profile (SPS profile_idc 66) and AUDs on Windows 10/11.
            string args = "-hide_banner -loglevel error "
                + "-f rawvideo -pix_fmt bgra -video_size " + targetWidth + "x" + targetHeight
                + " -framerate 30 -i pipe:0 -an "
                + "-c:v h264_mf -rate_control cbr -scenario display_remoting "
                + "-b:v " + videoBitrate + "k -g 60 -pix_fmt yuv420p "
                + "-bsf:v h264_metadata=aud=insert -f h264 pipe:1";
            ProcessStartInfo info = new ProcessStartInfo(ffmpegPath, args);
            info.UseShellExecute = false;
            info.CreateNoWindow = true;
            info.RedirectStandardInput = true;
            info.RedirectStandardOutput = true;
            info.RedirectStandardError = true;
            info.WorkingDirectory = AppDomain.CurrentDomain.BaseDirectory;

            ffmpeg = new Process();
            ffmpeg.StartInfo = info;
            ffmpeg.Start();
            ffmpegInput = ffmpeg.StandardInput.BaseStream;
            ffmpegOutput = ffmpeg.StandardOutput.BaseStream;
            parser = new H264Parser();
            parser.OnConfig = delegate(byte[] sps, byte[] pps) { SendVideoConfig(sps, pps); };
            parser.OnVideo = delegate(byte[] data, bool key, long pts) { SendVideo(data, key, pts); };

            errorThread = new Thread(delegate()
            {
                try
                {
                    string line;
                    while ((line = ffmpeg.StandardError.ReadLine()) != null) Log("ffmpeg: " + line);
                }
                catch { }
            });
            errorThread.IsBackground = true;
            errorThread.Start();
        }

        private void StartAudio()
        {
            if (!audioEnabled) return;
            audioQueue = new BlockingCollection<AudioPacket>(200);
            audioCapture = new LoopbackAudioCapture();
            audioCapture.OnLog = Log;
            audioCapture.OnConfig = delegate(int rate, int channels)
            {
                try
                {
                    lock (writeLock)
                    {
                        LanCastProtocol.WriteFrame(stream, LanCastProtocol.TypeAudioConfig,
                            LanCastProtocol.BuildAudioConfig(rate, channels));
                    }
                    Log("Audio config: " + rate + " Hz / " + channels + " ch");
                }
                catch (Exception ex) { Log("Audio config failed: " + ex.Message); }
            };
            audioCapture.OnData = delegate(byte[] pcm, long ptsUs)
            {
                if (!running || stream == null) return;
                if (audioDelayMs <= 0)
                {
                    SendAudioPacket(pcm, ptsUs);
                    return;
                }
                AudioPacket packet = new AudioPacket();
                packet.Data = pcm;
                packet.PtsUs = ptsUs;
                packet.DueTicks = Stopwatch.GetTimestamp()
                    + (long)(audioDelayMs / 1000.0 * Stopwatch.Frequency);
                if (!audioQueue.TryAdd(packet))
                {
                    AudioPacket dropped;
                    audioQueue.TryTake(out dropped);
                    audioQueue.TryAdd(packet);
                }
            };
            audioThread = new Thread(AudioSenderLoop);
            audioThread.IsBackground = true;
            audioThread.Name = "LanCastAudioDelay";
            audioThread.Start();
            audioCapture.Start();
            Log("Audio delay: " + audioDelayMs + " ms");
        }

        private void AudioSenderLoop()
        {
            while (running)
            {
                AudioPacket packet;
                try
                {
                    if (!audioQueue.TryTake(out packet, 500)) continue;
                }
                catch (InvalidOperationException)
                {
                    break;
                }
                while (running)
                {
                    long waitTicks = packet.DueTicks - Stopwatch.GetTimestamp();
                    if (waitTicks <= 0) break;
                    int waitMs = (int)(waitTicks * 1000L / Stopwatch.Frequency);
                    if (waitMs < 1) waitMs = 1;
                    Thread.Sleep(Math.Min(waitMs, 50));
                }
                if (!running) break;
                SendAudioPacket(packet.Data, packet.PtsUs);
            }
        }

        private void SendAudioPacket(byte[] pcm, long ptsUs)
        {
            if (!running || stream == null) return;
            try
            {
                lock (writeLock)
                {
                    LanCastProtocol.WriteFrame(stream, LanCastProtocol.TypeAudio,
                        LanCastProtocol.BuildAudioPayload(ptsUs, pcm));
                }
            }
            catch (Exception ex) { Log("Audio send failed: " + ex.Message); }
        }

        private void CancelAudioQueue()
        {
            if (audioQueue != null)
            {
                try { audioQueue.CompleteAdding(); } catch { }
            }
            if (audioThread != null && audioThread != Thread.CurrentThread)
            {
                audioThread.Join(600);
                audioThread = null;
            }
            audioQueue = null;
        }

        private void CaptureLoop()
        {
            Rectangle bounds = Screen.PrimaryScreen.Bounds;
            Bitmap full = null;
            Bitmap scaled = null;
            Graphics fullGraphics = null;
            Graphics scaledGraphics = null;
            try
            {
                full = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format32bppArgb);
                fullGraphics = Graphics.FromImage(full);
                scaled = new Bitmap(targetWidth, targetHeight, PixelFormat.Format32bppArgb);
                scaledGraphics = Graphics.FromImage(scaled);
                scaledGraphics.InterpolationMode = InterpolationMode.Bilinear;
                scaledGraphics.PixelOffsetMode = PixelOffsetMode.HighSpeed;
                scaledGraphics.CompositingMode = CompositingMode.SourceCopy;

                Stopwatch clock = Stopwatch.StartNew();
                while (running)
                {
                    long frameStart = clock.ElapsedMilliseconds;
                    fullGraphics.CopyFromScreen(bounds.Left, bounds.Top, 0, 0,
                        bounds.Size, CopyPixelOperation.SourceCopy);
                    scaledGraphics.DrawImage(full, 0, 0, targetWidth, targetHeight);
                    byte[] bytes = ReadPixels(scaled);
                    ffmpegInput.Write(bytes, 0, bytes.Length);
                    ffmpegInput.Flush();

                    long elapsed = clock.ElapsedMilliseconds - frameStart;
                    int sleep = 33 - (int)elapsed;
                    if (sleep > 0) Thread.Sleep(sleep);
                }
            }
            catch (Exception ex)
            {
                if (running) Log("Screen capture stopped: " + ex.Message);
                running = false;
            }
            finally
            {
                if (scaledGraphics != null) scaledGraphics.Dispose();
                if (fullGraphics != null) fullGraphics.Dispose();
                if (scaled != null) scaled.Dispose();
                if (full != null) full.Dispose();
            }
        }

        private static byte[] ReadPixels(Bitmap bitmap)
        {
            int width = bitmap.Width;
            int height = bitmap.Height;
            int rowBytes = width * 4;
            byte[] result = new byte[rowBytes * height];
            BitmapData data = bitmap.LockBits(new Rectangle(0, 0, width, height),
                ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            try
            {
                int stride = data.Stride;
                int absStride = Math.Abs(stride);
                for (int y = 0; y < height; y++)
                {
                    int sourceY = stride >= 0 ? y : height - 1 - y;
                    IntPtr source = IntPtr.Add(data.Scan0, sourceY * absStride);
                    Marshal.Copy(source, result, y * rowBytes, rowBytes);
                }
            }
            finally
            {
                bitmap.UnlockBits(data);
            }
            return result;
        }

        private void ReadFfmpegLoop()
        {
            try
            {
                byte[] buffer = new byte[16384];
                while (running)
                {
                    int read = ffmpegOutput.Read(buffer, 0, buffer.Length);
                    if (read <= 0) break;
                    parser.Feed(buffer, read);
                }
                if (running) Log("ffmpeg output ended");
            }
            catch (Exception ex)
            {
                if (running) Log("H.264 reader stopped: " + ex.Message);
            }
        }

        private void SendVideoConfig(byte[] sps, byte[] pps)
        {
            if (!running || stream == null) return;
            try
            {
                lock (writeLock)
                {
                    LanCastProtocol.WriteFrame(stream, LanCastProtocol.TypeVideoConfig,
                        LanCastProtocol.BuildVideoConfig(targetWidth, targetHeight, sps, pps));
                }
                Log("Video config sent");
            }
            catch (Exception ex)
            {
                Log("Video config failed: " + ex.Message);
                running = false;
            }
        }

        private void SendVideo(byte[] data, bool keyframe, long ptsUs)
        {
            if (!running || stream == null) return;
            try
            {
                lock (writeLock)
                {
                    LanCastProtocol.WriteFrame(stream, LanCastProtocol.TypeVideo,
                        LanCastProtocol.BuildVideoPayload(ptsUs, keyframe, data));
                }
            }
            catch (Exception ex)
            {
                Log("Video send failed: " + ex.Message);
                running = false;
            }
        }

        private void CloseFfmpeg()
        {
            if (ffmpegInput != null)
            {
                try { ffmpegInput.Flush(); } catch { }
                try { ffmpegInput.Close(); } catch { }
                ffmpegInput = null;
            }
            if (ffmpeg != null)
            {
                try
                {
                    if (!ffmpeg.HasExited)
                    {
                        ffmpeg.WaitForExit(400);
                        if (!ffmpeg.HasExited) ffmpeg.Kill();
                    }
                }
                catch { }
                try { ffmpeg.Dispose(); } catch { }
                ffmpeg = null;
            }
            ffmpegOutput = null;
        }

        private void CloseNetwork()
        {
            if (stream != null)
            {
                try { stream.Close(); } catch { }
                stream = null;
            }
            if (client != null)
            {
                try { client.Close(); } catch { }
                client = null;
            }
        }

        private void State(string state)
        {
            Action<string> handler = OnState;
            if (handler != null) handler(state);
        }

        private void Log(string message)
        {
            Action<string> handler = OnLog;
            if (handler != null) handler(message);
        }

        private static int ReadJsonInt(string json, string key, int fallback)
        {
            Match match = Regex.Match(json, "\"" + key + "\"\\s*:\\s*(\\d+)");
            int value;
            if (match.Success && int.TryParse(match.Groups[1].Value, out value)) return value;
            return fallback;
        }

        private static int[] FitSize(int width, int height, int maxDim, int maxPixels)
        {
            if (maxDim < 160) maxDim = 160;
            if (maxPixels < 320 * 240) maxPixels = 320 * 240;
            double scale = 1.0;
            int longSide = Math.Max(width, height);
            if (longSide > maxDim) scale = maxDim / (double)longSide;
            double pixels = (double)width * height * scale * scale;
            if (pixels > maxPixels) scale *= Math.Sqrt(maxPixels / pixels);
            int w = Even((int)Math.Floor(width * scale));
            int h = Even((int)Math.Floor(height * scale));
            while ((long)w * h > maxPixels && (w > 2 || h > 2))
            {
                if (w >= h && w > 2) w -= 2; else if (h > 2) h -= 2; else break;
            }
            while (((w + 15) / 16) * ((h + 15) / 16) > 3600)
            {
                if (w >= h && w > 2) w -= 2; else if (h > 2) h -= 2; else break;
            }
            return new int[] { w, h };
        }

        private static int Even(int value)
        {
            return value <= 2 ? 2 : (value & ~1);
        }

        private sealed class AudioPacket
        {
            public byte[] Data;
            public long PtsUs;
            public long DueTicks;
        }
    }
}
