using System;
using System.Collections.Generic;

namespace LanCastSender
{
    /// <summary>
    /// Splits the Annex-B stream from ffmpeg into access units using the AUD NAL
    /// (type 9) that we ask libx264 to emit. SPS/PPS are forwarded once as codec config.
    /// </summary>
    public sealed class H264Parser
    {
        public Action<byte[], byte[]> OnConfig;
        public Action<byte[], bool, long> OnVideo;

        private readonly List<byte> buffer = new List<byte>();
        private readonly List<byte> accessUnit = new List<byte>();
        private byte[] sps;
        private byte[] pps;
        private bool configSent;
        private bool hasVcl;
        private long frameIndex;

        public void Feed(byte[] data, int count)
        {
            for (int i = 0; i < count; i++) buffer.Add(data[i]);
            Parse();
        }

        public void Flush()
        {
            if (hasVcl) EmitAccessUnit();
        }

        private void Parse()
        {
            while (true)
            {
                int first = FindStartCode(0);
                if (first < 0)
                {
                    if (buffer.Count > 4) buffer.RemoveRange(0, buffer.Count - 4);
                    return;
                }
                if (first > 0) buffer.RemoveRange(0, first);
                int second = FindStartCode(3);
                if (second < 0) return;

                byte[] nal = new byte[second];
                buffer.CopyTo(0, nal, 0, second);
                buffer.RemoveRange(0, second);
                ProcessNal(nal);
            }
        }

        private void ProcessNal(byte[] nal)
        {
            int sc = StartCodeLength(nal);
            if (sc == 0 || sc >= nal.Length) return;
            int type = nal[sc] & 0x1f;

            if (type == 9) // access unit delimiter
            {
                if (hasVcl) EmitAccessUnit();
                accessUnit.Clear();
                hasVcl = false;
                Add(nal);
                return;
            }

            Add(nal);
            if (type == 7 || type == 8)
            {
                if (type == 7) sps = nal;
                else pps = nal;
                TrySendConfig();
            }
            if (type == 1 || type == 5) hasVcl = true;
        }

        private void Add(byte[] nal)
        {
            accessUnit.AddRange(nal);
        }

        private void TrySendConfig()
        {
            if (sps == null || pps == null) return;
            if (configSent) return;
            configSent = true;
            if (OnConfig != null) OnConfig(sps, pps);
        }

        private void EmitAccessUnit()
        {
            if (!hasVcl || accessUnit.Count == 0) return;
            byte[] data = accessUnit.ToArray();
            bool key = ContainsIdr(data);
            long ptsUs = frameIndex * 33333L;
            frameIndex++;
            if (OnVideo != null) OnVideo(data, key, ptsUs);
            accessUnit.Clear();
            hasVcl = false;
        }

        private static bool ContainsIdr(byte[] data)
        {
            for (int i = 0; i + 3 < data.Length; i++)
            {
                if (StartCodeLengthAt(data, i) > 0)
                {
                    int sc = StartCodeLengthAt(data, i);
                    int idx = i + sc;
                    if (idx < data.Length && (data[idx] & 0x1f) == 5) return true;
                    i = idx;
                }
            }
            return false;
        }

        private int FindStartCode(int from)
        {
            for (int i = from; i + 2 < buffer.Count; i++)
            {
                if (StartCodeLengthAt(buffer, i) > 0) return i;
            }
            return -1;
        }

        private static int StartCodeLength(byte[] data)
        {
            return StartCodeLengthAt(data, 0);
        }

        private static int StartCodeLengthAt(IList<byte> data, int i)
        {
            if (i + 3 < data.Count && data[i] == 0 && data[i + 1] == 0
                && data[i + 2] == 0 && data[i + 3] == 1) return 4;
            if (i + 2 < data.Count && data[i] == 0 && data[i + 1] == 0
                && data[i + 2] == 1) return 3;
            return 0;
        }
    }
}
