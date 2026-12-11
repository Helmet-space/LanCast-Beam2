package com.lancast.screenlink.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.Charset;

/**
 * LanCast wire protocol, version 1.
 *
 * <pre>
 * Frame: [payloadLength:4 big-endian][type:1][payload]
 * </pre>
 *
 * The 4-byte length only covers the payload, not the type byte. Control frames are
 * UTF-8 JSON. Video frames are binary. See docs/PROTOCOL.md for the full contract.
 */
public final class Protocol {
    public static final int VERSION = 1;
    public static final int DEFAULT_DISCOVERY_PORT = 47820;
    public static final int DEFAULT_STREAM_PORT = 47821;

    public static final int MAX_PAYLOAD = 8 * 1024 * 1024;
    public static final int MAX_DIMENSION = 1280;
    /** 1280x720 = 921600 pixels = H.264 level 3.1 macroblock limit. */
    public static final int MAX_PIXELS = 921600;

    public static final int TYPE_HELLO = 1;
    public static final int TYPE_WELCOME = 2;
    public static final int TYPE_VIDEO_CONFIG = 3;
    public static final int TYPE_VIDEO = 4;
    public static final int TYPE_BYE = 5;
    public static final int TYPE_AUDIO_CONFIG = 16;
    public static final int TYPE_AUDIO = 17;

    public static final int VIDEO_FLAG_KEYFRAME = 1;
    public static final int AUDIO_ENCODING_PCM16 = 1;

    public static final String DISCOVER_QUERY = "LANCAST/1 DISCOVER";
    public static final String OFFER_PREFIX = "LANCAST/1 OFFER ";

    public static final Charset UTF8 = Charset.forName("UTF-8");

    private Protocol() {
    }

    public static final class Frame {
        public final int type;
        public final byte[] payload;

        public Frame(int type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }
    }

    public static Frame readFrame(DataInputStream in) throws IOException {
        int length;
        try {
            length = in.readInt();
        } catch (EOFException e) {
            throw e;
        }
        if (length < 0 || length > MAX_PAYLOAD) {
            throw new IOException("Invalid frame length: " + length);
        }
        int type = in.readUnsignedByte();
        byte[] payload = new byte[length];
        in.readFully(payload);
        return new Frame(type, payload);
    }

    public static void writeFrame(DataOutputStream out, int type, byte[] payload) throws IOException {
        if (payload == null) {
            payload = new byte[0];
        }
        if (payload.length > MAX_PAYLOAD) {
            throw new IOException("Frame too large: " + payload.length);
        }
        out.writeInt(payload.length);
        out.writeByte(type & 0xff);
        out.write(payload);
    }

    public static byte[] buildVideoConfig(int width, int height, byte[] csd0, byte[] csd1) {
        byte[] a = csd0 == null ? new byte[0] : csd0;
        byte[] b = csd1 == null ? new byte[0] : csd1;
        byte[] out = new byte[4 + 4 + 4 + a.length + 4 + b.length];
        int p = 0;
        p = putInt(out, p, width);
        p = putInt(out, p, height);
        p = putInt(out, p, a.length);
        System.arraycopy(a, 0, out, p, a.length);
        p += a.length;
        p = putInt(out, p, b.length);
        System.arraycopy(b, 0, out, p, b.length);
        return out;
    }

    public static VideoConfig parseVideoConfig(byte[] payload) throws IOException {
        if (payload.length < 16) {
            throw new IOException("Video config too short");
        }
        int p = 0;
        int w = getInt(payload, p);
        p += 4;
        int h = getInt(payload, p);
        p += 4;
        int aLen = getInt(payload, p);
        p += 4;
        if (aLen < 0 || p + aLen + 4 > payload.length) {
            throw new IOException("Bad csd0 length");
        }
        byte[] a = new byte[aLen];
        System.arraycopy(payload, p, a, 0, aLen);
        p += aLen;
        int bLen = getInt(payload, p);
        p += 4;
        if (bLen < 0 || p + bLen > payload.length) {
            throw new IOException("Bad csd1 length");
        }
        byte[] b = new byte[bLen];
        System.arraycopy(payload, p, b, 0, bLen);
        if (w <= 0 || h <= 0 || w > 8192 || h > 8192) {
            throw new IOException("Bad video size " + w + "x" + h);
        }
        return new VideoConfig(w, h, a, b);
    }

    public static byte[] buildVideoPayload(long ptsUs, boolean keyframe, byte[] data) {
        byte[] out = new byte[9 + data.length];
        putLong(out, 0, ptsUs);
        out[8] = (byte) (keyframe ? VIDEO_FLAG_KEYFRAME : 0);
        System.arraycopy(data, 0, out, 9, data.length);
        return out;
    }

    public static VideoFrame parseVideoPayload(byte[] payload) throws IOException {
        if (payload.length < 9) {
            throw new IOException("Video frame too short");
        }
        long pts = getLong(payload, 0);
        int flags = payload[8] & 0xff;
        byte[] data = new byte[payload.length - 9];
        System.arraycopy(payload, 9, data, 0, data.length);
        return new VideoFrame(pts, (flags & VIDEO_FLAG_KEYFRAME) != 0, data);
    }

    public static byte[] buildBye(String reason) {
        return ("{\"reason\":" + quote(reason) + "}").getBytes(UTF8);
    }

    /**
     * Audio config: sampleRate(4), channels(4), encoding(4). v1 encoding is
     * {@link #AUDIO_ENCODING_PCM16} (interleaved little-endian 16-bit PCM).
     */
    public static byte[] buildAudioConfig(int sampleRate, int channels, int encoding) {
        byte[] out = new byte[12];
        putInt(out, 0, sampleRate);
        putInt(out, 4, channels);
        putInt(out, 8, encoding);
        return out;
    }

    public static AudioConfig parseAudioConfig(byte[] payload) throws IOException {
        if (payload.length < 12) {
            throw new IOException("Audio config too short");
        }
        int sampleRate = getInt(payload, 0);
        int channels = getInt(payload, 4);
        int encoding = getInt(payload, 8);
        if (sampleRate < 8000 || sampleRate > 48000 || channels < 1 || channels > 2
                || encoding != AUDIO_ENCODING_PCM16) {
            throw new IOException("Unsupported audio config: " + sampleRate + "Hz/"
                    + channels + "ch/" + encoding);
        }
        return new AudioConfig(sampleRate, channels, encoding);
    }

    /** Audio payload: ptsUs(8) followed by interleaved PCM16LE bytes. */
    public static byte[] buildAudioPayload(long ptsUs, byte[] data) {
        byte[] out = new byte[8 + data.length];
        putLong(out, 0, ptsUs);
        System.arraycopy(data, 0, out, 8, data.length);
        return out;
    }

    public static AudioFrame parseAudioPayload(byte[] payload) throws IOException {
        if (payload.length < 8) {
            throw new IOException("Audio frame too short");
        }
        long pts = getLong(payload, 0);
        byte[] data = new byte[payload.length - 8];
        System.arraycopy(payload, 8, data, 0, data.length);
        return new AudioFrame(pts, data);
    }

    /** Minimal JSON string escaping, enough for the short control fields we send. */
    public static String quote(String value) {
        if (value == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static int putInt(byte[] out, int p, int v) {
        out[p] = (byte) (v >>> 24);
        out[p + 1] = (byte) (v >>> 16);
        out[p + 2] = (byte) (v >>> 8);
        out[p + 3] = (byte) v;
        return p + 4;
    }

    private static void putLong(byte[] out, int p, long v) {
        out[p] = (byte) (v >>> 56);
        out[p + 1] = (byte) (v >>> 48);
        out[p + 2] = (byte) (v >>> 40);
        out[p + 3] = (byte) (v >>> 32);
        out[p + 4] = (byte) (v >>> 24);
        out[p + 5] = (byte) (v >>> 16);
        out[p + 6] = (byte) (v >>> 8);
        out[p + 7] = (byte) v;
    }

    private static int getInt(byte[] in, int p) {
        return ((in[p] & 0xff) << 24)
                | ((in[p + 1] & 0xff) << 16)
                | ((in[p + 2] & 0xff) << 8)
                | (in[p + 3] & 0xff);
    }

    private static long getLong(byte[] in, int p) {
        return ((long) (in[p] & 0xff) << 56)
                | ((long) (in[p + 1] & 0xff) << 48)
                | ((long) (in[p + 2] & 0xff) << 40)
                | ((long) (in[p + 3] & 0xff) << 32)
                | ((long) (in[p + 4] & 0xff) << 24)
                | ((long) (in[p + 5] & 0xff) << 16)
                | ((long) (in[p + 6] & 0xff) << 8)
                | (long) (in[p + 7] & 0xff);
    }
}
