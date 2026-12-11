package com.lancast.screenlink.sender;

import android.util.Log;

import com.lancast.screenlink.protocol.Protocol;
import com.lancast.screenlink.util.NetUtils;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns the sender-side TCP connection and a bounded writing queue. When the network
 * cannot keep up, video is dropped until the next keyframe instead of building seconds
 * of latency.
 */
public final class StreamWriter {
    private static final String TAG = "LanCastWriter";

    public interface Listener {
        void onError(String message);

        void onDisconnected();
    }

    private final String host;
    private final int port;
    private final Listener listener;
    /** Video is bounded separately so audio cannot evict a video keyframe. */
    private final ArrayBlockingQueue<Packet> videoQueue = new ArrayBlockingQueue<Packet>(8);
    private final ArrayBlockingQueue<Packet> audioQueue = new ArrayBlockingQueue<Packet>(24);
    private final AtomicBoolean keyframeNeeded = new AtomicBoolean(true);
    private final AtomicBoolean failureReported = new AtomicBoolean(false);

    private volatile boolean running;
    private volatile boolean connected;
    private volatile boolean awaitKeyframe = true;
    private volatile int maxDim = Protocol.MAX_DIMENSION;
    private volatile int maxPixels = Protocol.MAX_PIXELS;
    private volatile int fps = 30;

    private Socket socket;
    private DataOutputStream out;
    private Thread thread;

    public StreamWriter(String host, int port, Listener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    public void connect() throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 5000);
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.setSendBufferSize(512 * 1024);
        s.setSoTimeout(5000);
        socket = s;
        out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 64 * 1024));

        JSONObject hello = new JSONObject();
        try {
            hello.put("v", Protocol.VERSION);
            hello.put("name", NetUtils.deviceName());
            hello.put("codec", "avc");
        } catch (Throwable t) {
            throw new IOException("Cannot build HELLO", t);
        }
        Protocol.writeFrame(out, Protocol.TYPE_HELLO, hello.toString().getBytes(Protocol.UTF8));
        out.flush();

        DataInputStream in = new DataInputStream(
                new BufferedInputStream(s.getInputStream(), 16 * 1024));
        Protocol.Frame welcome = Protocol.readFrame(in);
        if (welcome.type != Protocol.TYPE_WELCOME) {
            throw new IOException("Expected WELCOME, got " + welcome.type);
        }
        JSONObject json;
        try {
            json = new JSONObject(new String(welcome.payload, Protocol.UTF8));
        } catch (Throwable t) {
            throw new IOException("Invalid WELCOME", t);
        }
        maxDim = json.optInt("maxDim", Protocol.MAX_DIMENSION);
        maxPixels = json.optInt("maxPixels", Protocol.MAX_PIXELS);
        fps = json.optInt("fps", 30);
        connected = true;
        s.setSoTimeout(0);
        Log.i(TAG, "Connected to " + host + ":" + port + " maxDim=" + maxDim
                + " maxPixels=" + maxPixels);
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                writeLoop();
            }
        }, "LanCast-writer");
        thread.start();
    }

    public int getMaxDim() {
        return maxDim;
    }

    public int getMaxPixels() {
        return maxPixels;
    }

    public int getFps() {
        return fps;
    }

    public boolean isConnected() {
        return connected;
    }

    public void sendConfig(int width, int height, byte[] csd0, byte[] csd1) {
        if (!running) {
            return;
        }
        byte[] payload = Protocol.buildVideoConfig(width, height, csd0, csd1);
        Packet packet = new Packet(Protocol.TYPE_VIDEO_CONFIG, payload);
        if (!videoQueue.offer(packet)) {
            videoQueue.clear();
            awaitKeyframe = true;
            keyframeNeeded.set(true);
            videoQueue.offer(packet);
        }
        Log.i(TAG, "Queued codec config " + width + "x" + height
                + " csd0=" + (csd0 == null ? 0 : csd0.length)
                + " csd1=" + (csd1 == null ? 0 : csd1.length));
    }

    public void sendVideo(byte[] data, long ptsUs, boolean keyframe) {
        if (!running || data == null || data.length == 0) {
            return;
        }
        if (awaitKeyframe) {
            if (!keyframe) {
                return;
            }
            awaitKeyframe = false;
        }
        byte[] payload = Protocol.buildVideoPayload(ptsUs, keyframe, data);
        Packet packet = new Packet(Protocol.TYPE_VIDEO, payload);
        if (!videoQueue.offer(packet)) {
            videoQueue.clear();
            awaitKeyframe = true;
            keyframeNeeded.set(true);
            if (keyframe && videoQueue.offer(packet)) {
                awaitKeyframe = false;
            }
        }
    }

    /** Must be called before the first audio frame. */
    public void sendAudioConfig(int sampleRate, int channels) {
        if (!running) {
            return;
        }
        byte[] payload = Protocol.buildAudioConfig(sampleRate, channels,
                Protocol.AUDIO_ENCODING_PCM16);
        Packet packet = new Packet(Protocol.TYPE_AUDIO_CONFIG, payload);
        if (!audioQueue.offer(packet)) {
            audioQueue.clear();
            audioQueue.offer(packet);
        }
    }

    /** Queues interleaved PCM16LE audio; drops the oldest block if the LAN is behind. */
    public void sendAudio(byte[] data, long ptsUs) {
        if (!running || data == null || data.length == 0) {
            return;
        }
        Packet packet = new Packet(Protocol.TYPE_AUDIO,
                Protocol.buildAudioPayload(ptsUs, data));
        if (!audioQueue.offer(packet)) {
            audioQueue.poll();
            audioQueue.offer(packet);
        }
    }

    /** Called by the encoder thread; asks it to request an IDR from MediaCodec. */
    public boolean consumeKeyframeRequest() {
        return keyframeNeeded.getAndSet(false);
    }

    public void close() {
        running = false;
        connected = false;
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
        socket = null;
        Thread t = thread;
        if (t != null && t != Thread.currentThread()) {
            t.interrupt();
            try {
                t.join(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        thread = null;
        videoQueue.clear();
        audioQueue.clear();
    }

    private void writeLoop() {
        try {
            while (running) {
                // Prefer audio slightly so a busy video stream cannot starve it.
                Packet packet = audioQueue.poll();
                if (packet == null) {
                    packet = videoQueue.poll();
                }
                if (packet == null) {
                    packet = audioQueue.poll(10, TimeUnit.MILLISECONDS);
                }
                if (packet == null) {
                    packet = videoQueue.poll(10, TimeUnit.MILLISECONDS);
                }
                if (packet == null) {
                    continue;
                }
                Protocol.writeFrame(out, packet.type, packet.payload);
                out.flush();
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            if (running) {
                Log.e(TAG, "Write loop failed", t);
                running = false;
                connected = false;
                if (failureReported.compareAndSet(false, true)) {
                    listener.onError("網路發送失敗: " + t.getMessage());
                }
            }
        }
    }

    private static final class Packet {
        final int type;
        final byte[] payload;

        Packet(int type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }
    }
}
