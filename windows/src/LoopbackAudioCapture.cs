using System;
using System.Diagnostics;
using NAudio.Wave;

namespace LanCastSender
{
    /// <summary>
    /// Captures the Windows default playback device via WASAPI loopback. This is the
    /// system playback mix, not the microphone, so muting the speakers does not remove
    /// the samples sent to the receiver.
    /// </summary>
    public sealed class LoopbackAudioCapture
    {
        public Action<int, int> OnConfig;
        public Action<byte[], long> OnData;
        public Action<string> OnLog;

        private WasapiLoopbackCapture capture;
        private volatile bool running;
        private int lastRate;
        private int lastChannels;
        private readonly Stopwatch clock = Stopwatch.StartNew();

        public void Start()
        {
            running = true;
            try
            {
                capture = new WasapiLoopbackCapture();
                WaveFormat format = capture.WaveFormat;
                int channels = Math.Min(2, format.Channels);
                lastRate = format.SampleRate;
                lastChannels = channels;
                if (OnConfig != null) OnConfig(format.SampleRate, channels);
                capture.DataAvailable += OnDataAvailable;
                capture.RecordingStopped += OnRecordingStopped;
                capture.StartRecording();
                Log("Audio loopback: " + format.SampleRate + " Hz / " + format.Channels
                    + " ch / " + format.Encoding + " " + format.BitsPerSample + "-bit");
            }
            catch (Exception ex)
            {
                running = false;
                Log("Audio loopback unavailable: " + ex.Message);
            }
        }

        public void Stop()
        {
            running = false;
            if (capture != null)
            {
                try { capture.StopRecording(); } catch { }
                try { capture.Dispose(); } catch { }
                capture = null;
            }
        }

        private void OnDataAvailable(object sender, WaveInEventArgs e)
        {
            if (!running || e.BytesRecorded <= 0) return;
            try
            {
                WaveFormat format = capture.WaveFormat;
                int channels = Math.Min(2, format.Channels);
                if (channels != lastChannels || format.SampleRate != lastRate)
                {
                    lastChannels = channels;
                    lastRate = format.SampleRate;
                    if (OnConfig != null) OnConfig(lastRate, lastChannels);
                }
                byte[] pcm = ConvertToPcm16(e.Buffer, e.BytesRecorded, format, channels);
                if (pcm != null && pcm.Length > 0)
                {
                    long ptsUs = clock.ElapsedTicks * 1000000L / Stopwatch.Frequency;
                    if (OnData != null) OnData(pcm, ptsUs);
                }
            }
            catch (Exception ex)
            {
                Log("Audio conversion failed: " + ex.Message);
            }
        }

        private static byte[] ConvertToPcm16(byte[] source, int bytes, WaveFormat format, int outChannels)
        {
            int frames = bytes / format.BlockAlign;
            if (frames <= 0) return null;
            short[] output = new short[frames * outChannels];

            if (format.Encoding == WaveFormatEncoding.IeeeFloat && format.BitsPerSample == 32)
            {
                int samples = frames * format.Channels;
                float[] floats = new float[samples];
                Buffer.BlockCopy(source, 0, floats, 0, Math.Min(bytes, samples * 4));
                for (int f = 0; f < frames; f++)
                {
                    for (int c = 0; c < outChannels; c++)
                    {
                        float v = floats[f * format.Channels + c];
                        if (float.IsNaN(v) || float.IsInfinity(v)) v = 0f;
                        if (v > 1f) v = 1f;
                        if (v < -1f) v = -1f;
                        output[f * outChannels + c] = (short)(v * 32767f);
                    }
                }
            }
            else if (format.Encoding == WaveFormatEncoding.Pcm && format.BitsPerSample == 16)
            {
                short[] input = new short[frames * format.Channels];
                Buffer.BlockCopy(source, 0, input, 0, Math.Min(bytes, input.Length * 2));
                for (int f = 0; f < frames; f++)
                {
                    for (int c = 0; c < outChannels; c++)
                        output[f * outChannels + c] = input[f * format.Channels + c];
                }
            }
            else
            {
                return null;
            }

            byte[] pcm = new byte[output.Length * 2];
            Buffer.BlockCopy(output, 0, pcm, 0, pcm.Length);
            return pcm;
        }

        private void OnRecordingStopped(object sender, StoppedEventArgs e)
        {
            if (e.Exception != null) Log("Audio stopped: " + e.Exception.Message);
        }

        private void Log(string message)
        {
            if (OnLog != null) OnLog(message);
        }
    }
}
