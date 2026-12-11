import com.lancast.screenlink.protocol.AudioConfig;
import com.lancast.screenlink.protocol.AudioFrame;
import com.lancast.screenlink.protocol.Protocol;
import com.lancast.screenlink.protocol.VideoConfig;
import com.lancast.screenlink.protocol.VideoFrame;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Arrays;

/** Dependency-free self-test for the wire format. Run scripts/protocol-selftest.ps1. */
public final class ProtocolSelfTest {
    private static int assertions;

    public static void main(String[] args) throws Exception {
        frameRoundTrip();
        videoConfigRoundTrip();
        videoFrameRoundTrip();
        audioRoundTrip();
        byeFrame();
        System.out.println("ALL PROTOCOL TESTS PASSED (" + assertions + " assertions)");
    }

    private static void frameRoundTrip() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        byte[] payload = "hello 局域網".getBytes(Protocol.UTF8);
        Protocol.writeFrame(out, Protocol.TYPE_HELLO, payload);
        out.flush();

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        Protocol.Frame frame = Protocol.readFrame(in);
        check(frame.type == Protocol.TYPE_HELLO, "type round trip");
        check(Arrays.equals(frame.payload, payload), "payload round trip");
    }

    private static void videoConfigRoundTrip() throws Exception {
        byte[] sps = new byte[]{0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1f};
        byte[] pps = new byte[]{0, 0, 0, 1, 0x68, (byte) 0xce, 0x3c, (byte) 0x80};
        byte[] payload = Protocol.buildVideoConfig(720, 1280, sps, pps);
        VideoConfig config = Protocol.parseVideoConfig(payload);
        check(config.width == 720, "config width");
        check(config.height == 1280, "config height");
        check(Arrays.equals(config.csd0, sps), "config csd0");
        check(Arrays.equals(config.csd1, pps), "config csd1");
    }

    private static void videoFrameRoundTrip() throws Exception {
        byte[] annexB = new byte[]{0, 0, 0, 1, 0x65, 1, 2, 3, 4};
        byte[] payload = Protocol.buildVideoPayload(123456789L, true, annexB);
        VideoFrame frame = Protocol.parseVideoPayload(payload);
        check(frame.ptsUs == 123456789L, "pts");
        check(frame.keyframe, "keyframe flag");
        check(Arrays.equals(frame.data, annexB), "video data");

        byte[] noKey = Protocol.buildVideoPayload(42L, false, new byte[]{1});
        check(!Protocol.parseVideoPayload(noKey).keyframe, "non-key flag");
    }

    private static void audioRoundTrip() throws Exception {
        byte[] configPayload = Protocol.buildAudioConfig(44100, 2,
                Protocol.AUDIO_ENCODING_PCM16);
        AudioConfig config = Protocol.parseAudioConfig(configPayload);
        check(config.sampleRate == 44100, "audio sample rate");
        check(config.channels == 2, "audio channels");
        check(config.encoding == Protocol.AUDIO_ENCODING_PCM16, "audio encoding");

        byte[] pcm = new byte[]{0, 0, 1, 0, (byte) 0xff, (byte) 0xff};
        byte[] payload = Protocol.buildAudioPayload(987654L, pcm);
        AudioFrame frame = Protocol.parseAudioPayload(payload);
        check(frame.ptsUs == 987654L, "audio pts");
        check(Arrays.equals(frame.data, pcm), "audio pcm");
    }

    private static void byeFrame() throws Exception {
        byte[] payload = Protocol.buildBye("user_stop");
        check(new String(payload, Protocol.UTF8).contains("user_stop"), "bye reason");
        String quoted = Protocol.quote("a\"b\\c\n");
        check("\"a\\\"b\\\\c\\n\"".equals(quoted), "json quote: " + quoted);
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) {
            throw new AssertionError("FAILED: " + message);
        }
    }
}
