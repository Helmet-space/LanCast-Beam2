using System;
using System.IO;
using System.Net.Sockets;

namespace LanCastSender
{
    public static class LanCastProtocol
    {
        public const int Version = 1;
        public const int DefaultPort = 47821;
        public const int TypeHello = 1;
        public const int TypeWelcome = 2;
        public const int TypeVideoConfig = 3;
        public const int TypeVideo = 4;
        public const int TypeAudioConfig = 16;
        public const int TypeAudio = 17;
        public const int AudioEncodingPcm16 = 1;
        public const int MaxPayload = 8 * 1024 * 1024;

        public sealed class Frame
        {
            public int Type;
            public byte[] Payload;
        }

        public static Frame ReadFrame(NetworkStream stream)
        {
            byte[] header = ReadExact(stream, 4);
            int length = ReadInt32(header, 0);
            if (length < 0 || length > MaxPayload)
                throw new IOException("Invalid frame length: " + length);
            int type = ReadExact(stream, 1)[0];
            byte[] payload = ReadExact(stream, length);
            Frame frame = new Frame();
            frame.Type = type;
            frame.Payload = payload;
            return frame;
        }

        public static void WriteFrame(NetworkStream stream, int type, byte[] payload)
        {
            if (payload == null) payload = new byte[0];
            if (payload.Length > MaxPayload)
                throw new IOException("Frame too large");
            byte[] header = new byte[5];
            WriteInt32(header, 0, payload.Length);
            header[4] = (byte)type;
            stream.Write(header, 0, header.Length);
            if (payload.Length > 0) stream.Write(payload, 0, payload.Length);
            stream.Flush();
        }

        public static byte[] BuildVideoConfig(int width, int height, byte[] sps, byte[] pps)
        {
            if (sps == null) sps = new byte[0];
            if (pps == null) pps = new byte[0];
            byte[] data = new byte[16 + sps.Length + pps.Length];
            int p = 0;
            p = PutInt(data, p, width);
            p = PutInt(data, p, height);
            p = PutInt(data, p, sps.Length);
            Buffer.BlockCopy(sps, 0, data, p, sps.Length);
            p += sps.Length;
            p = PutInt(data, p, pps.Length);
            Buffer.BlockCopy(pps, 0, data, p, pps.Length);
            return data;
        }

        public static byte[] BuildAudioConfig(int sampleRate, int channels)
        {
            byte[] data = new byte[12];
            PutInt(data, 0, sampleRate);
            PutInt(data, 4, channels);
            PutInt(data, 8, AudioEncodingPcm16);
            return data;
        }

        public static byte[] BuildVideoPayload(long ptsUs, bool keyframe, byte[] annexB)
        {
            byte[] data = new byte[9 + annexB.Length];
            PutLong(data, 0, ptsUs);
            data[8] = (byte)(keyframe ? 1 : 0);
            Buffer.BlockCopy(annexB, 0, data, 9, annexB.Length);
            return data;
        }

        public static byte[] BuildAudioPayload(long ptsUs, byte[] pcm)
        {
            byte[] data = new byte[8 + pcm.Length];
            PutLong(data, 0, ptsUs);
            Buffer.BlockCopy(pcm, 0, data, 8, pcm.Length);
            return data;
        }

        public static string Quote(string value)
        {
            if (value == null) return "\"\"";
            return "\"" + value.Replace("\\", "\\\\").Replace("\"", "\\\"") + "\"";
        }

        private static byte[] ReadExact(NetworkStream stream, int count)
        {
            byte[] data = new byte[count];
            int offset = 0;
            while (offset < count)
            {
                int read = stream.Read(data, offset, count - offset);
                if (read <= 0) throw new EndOfStreamException("Connection closed");
                offset += read;
            }
            return data;
        }

        private static int PutInt(byte[] data, int offset, int value)
        {
            data[offset] = (byte)(value >> 24);
            data[offset + 1] = (byte)(value >> 16);
            data[offset + 2] = (byte)(value >> 8);
            data[offset + 3] = (byte)value;
            return offset + 4;
        }

        private static void PutLong(byte[] data, int offset, long value)
        {
            data[offset] = (byte)(value >> 56);
            data[offset + 1] = (byte)(value >> 48);
            data[offset + 2] = (byte)(value >> 40);
            data[offset + 3] = (byte)(value >> 32);
            data[offset + 4] = (byte)(value >> 24);
            data[offset + 5] = (byte)(value >> 16);
            data[offset + 6] = (byte)(value >> 8);
            data[offset + 7] = (byte)value;
        }

        public static int ReadInt32(byte[] data, int offset)
        {
            return (data[offset] << 24) | (data[offset + 1] << 16)
                | (data[offset + 2] << 8) | data[offset + 3];
        }

        public static void WriteInt32(byte[] data, int offset, int value)
        {
            data[offset] = (byte)(value >> 24);
            data[offset + 1] = (byte)(value >> 16);
            data[offset + 2] = (byte)(value >> 8);
            data[offset + 3] = (byte)value;
        }
    }
}
