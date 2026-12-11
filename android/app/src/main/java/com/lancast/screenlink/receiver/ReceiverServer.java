package com.lancast.screenlink.receiver;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import com.lancast.screenlink.protocol.AudioConfig;
import com.lancast.screenlink.protocol.AudioFrame;
import com.lancast.screenlink.protocol.Protocol;
import com.lancast.screenlink.protocol.VideoConfig;
import com.lancast.screenlink.protocol.VideoFrame;
import com.lancast.screenlink.util.NetUtils;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TCP stream server plus UDP discovery responder. One sender is accepted at a time;
 * a new connection replaces the previous one.
 */
public final class ReceiverServer {
    private static final String TAG = "LanCastReceiver";

    public interface Listener {
        void onListening(String addresses, int port);

        void onClientConnected(String senderName);

        void onClientDisconnected();

        void onError(String message);
    }

    private final Context context;
    private final VideoDecoder decoder;
    private final AudioPlayer audioPlayer = new AudioPlayer();
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final int streamPort;
    private final int discoveryPort;
    private final String deviceName;

    private volatile boolean running;
    private ServerSocket serverSocket;
    private DatagramSocket discoverySocket;
    private Thread acceptThread;
    private Thread discoveryThread;
    private WifiManager.MulticastLock multicastLock;
    private ClientHandler client;
    private final Object clientLock = new Object();

    public ReceiverServer(Context context, VideoDecoder decoder, Listener listener) {
        this.context = context.getApplicationContext();
        this.decoder = decoder;
        this.listener = listener;
        this.streamPort = Protocol.DEFAULT_STREAM_PORT;
        this.discoveryPort = Protocol.DEFAULT_DISCOVERY_PORT;
        this.deviceName = NetUtils.deviceName();
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(streamPort), 2);
        } catch (IOException e) {
            running = false;
            Log.e(TAG, "Cannot bind stream port", e);
            postError("無法監聽連接埠 " + streamPort + ": " + e.getMessage());
            return;
        }

        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "LanCast-accept");
        acceptThread.start();

        startDiscovery();
        postListening();
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }
        serverSocket = null;
        try {
            if (discoverySocket != null) {
                discoverySocket.close();
            }
        } catch (Throwable ignored) {
        }
        discoverySocket = null;
        synchronized (clientLock) {
            if (client != null) {
                client.close();
                client = null;
            }
        }
        audioPlayer.release();
        if (acceptThread != null) {
            acceptThread.interrupt();
            acceptThread = null;
        }
        if (discoveryThread != null) {
            discoveryThread.interrupt();
            discoveryThread = null;
        }
        releaseMulticastLock();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                socket.setTcpNoDelay(true);
                socket.setKeepAlive(true);
                synchronized (clientLock) {
                    if (client != null) {
                        client.close();
                    }
                    client = new ClientHandler(socket);
                    client.start();
                }
            } catch (IOException e) {
                if (running) {
                    Log.e(TAG, "Accept failed", e);
                    postError("接收連線失敗: " + e.getMessage());
                }
            }
        }
    }

    private void startDiscovery() {
        try {
            WifiManager wifi = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                multicastLock = wifi.createMulticastLock("LanCastDiscovery");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Throwable ignored) {
        }

        try {
            discoverySocket = new DatagramSocket(null);
            discoverySocket.setReuseAddress(true);
            discoverySocket.setBroadcast(true);
            discoverySocket.bind(new InetSocketAddress(discoveryPort));
        } catch (IOException e) {
            Log.e(TAG, "Cannot bind discovery port", e);
            postError("無法監聽發現連接埠 " + discoveryPort + ": " + e.getMessage());
            return;
        }

        discoveryThread = new Thread(new Runnable() {
            @Override
            public void run() {
                discoveryLoop();
            }
        }, "LanCast-discovery");
        discoveryThread.start();
    }

    private void discoveryLoop() {
        byte[] buffer = new byte[256];
        int[] screen = NetUtils.displaySize(context);
        while (running) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                discoverySocket.receive(packet);
                String query = new String(packet.getData(), packet.getOffset(), packet.getLength(),
                        Protocol.UTF8).trim();
                if (!Protocol.DISCOVER_QUERY.equals(query)) {
                    continue;
                }
                String encodedName = Base64.encodeToString(deviceName.getBytes(Protocol.UTF8),
                        Base64.URL_SAFE | Base64.NO_WRAP);
                String offer = Protocol.OFFER_PREFIX + encodedName + " " + streamPort + " "
                        + screen[0] + " " + screen[1];
                byte[] payload = offer.getBytes(Protocol.UTF8);
                discoverySocket.send(new DatagramPacket(payload, payload.length,
                        packet.getAddress(), packet.getPort()));
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "Discovery socket error", e);
                }
            } catch (Throwable t) {
                if (running) {
                    Log.w(TAG, "Discovery error", t);
                }
            }
        }
    }

    private void releaseMulticastLock() {
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Throwable ignored) {
        }
        multicastLock = null;
    }

    private void postListening() {
        final String addresses = NetUtils.joinAddresses(streamPort);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (running) {
                    listener.onListening(addresses, streamPort);
                }
            }
        });
    }

    private void postError(final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                listener.onError(message);
            }
        });
    }

    private void postConnected(final String name) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (running) {
                    listener.onClientConnected(name);
                }
            }
        });
    }

    private void postDisconnected() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (running) {
                    listener.onClientDisconnected();
                }
            }
        });
    }

    private final class ClientHandler implements Runnable {
        private final Socket socket;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private Thread thread;

        ClientHandler(Socket socket) {
            this.socket = socket;
        }

        void start() {
            thread = new Thread(this, "LanCast-client");
            thread.start();
        }

        void close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
                if (thread != null) {
                    thread.interrupt();
                }
            }
        }

        @Override
        public void run() {
            boolean connected = false;
            try {
                audioPlayer.reset();
                socket.setSoTimeout(20000);
                DataInputStream in = new DataInputStream(
                        new BufferedInputStream(socket.getInputStream(), 64 * 1024));
                DataOutputStream out = new DataOutputStream(
                        new BufferedOutputStream(socket.getOutputStream(), 16 * 1024));

                Protocol.Frame first = Protocol.readFrame(in);
                if (first.type != Protocol.TYPE_HELLO) {
                    throw new IOException("Expected HELLO, got " + first.type);
                }
                JSONObject hello = new JSONObject(new String(first.payload, Protocol.UTF8));
                String senderName = hello.optString("name", "發送端");

                int[] screen = NetUtils.displaySize(context);
                int maxDim = Math.min(Protocol.MAX_DIMENSION,
                        Math.max(screen[0], screen[1]));
                long screenPixels = (long) screen[0] * (long) screen[1];
                int maxPixels = (int) Math.min((long) Protocol.MAX_PIXELS, screenPixels);
                maxPixels = Math.max(320 * 240, maxPixels);
                JSONObject welcome = new JSONObject();
                welcome.put("v", Protocol.VERSION);
                welcome.put("name", deviceName);
                welcome.put("screenW", screen[0]);
                welcome.put("screenH", screen[1]);
                welcome.put("maxDim", maxDim);
                welcome.put("maxPixels", maxPixels);
                welcome.put("fps", 30);
                Protocol.writeFrame(out, Protocol.TYPE_WELCOME,
                        welcome.toString().getBytes(Protocol.UTF8));
                out.flush();

                connected = true;
                postConnected(senderName);
                Log.i(TAG, "Sender connected: " + senderName);

                while (running && !closed.get()) {
                    Protocol.Frame frame = Protocol.readFrame(in);
                    if (frame.type == Protocol.TYPE_VIDEO_CONFIG) {
                        VideoConfig config = Protocol.parseVideoConfig(frame.payload);
                        decoder.configure(config.width, config.height, config.csd0, config.csd1);
                    } else if (frame.type == Protocol.TYPE_VIDEO) {
                        VideoFrame video = Protocol.parseVideoPayload(frame.payload);
                        decoder.queueVideo(video.data, video.ptsUs, video.keyframe);
                    } else if (frame.type == Protocol.TYPE_AUDIO_CONFIG) {
                        AudioConfig config = Protocol.parseAudioConfig(frame.payload);
                        audioPlayer.configure(config);
                    } else if (frame.type == Protocol.TYPE_AUDIO) {
                        AudioFrame audio = Protocol.parseAudioPayload(frame.payload);
                        audioPlayer.queueAudio(audio);
                    } else if (frame.type == Protocol.TYPE_BYE) {
                        break;
                    }
                }
            } catch (SocketTimeoutException e) {
                Log.i(TAG, "Sender timed out");
            } catch (EOFException e) {
                Log.i(TAG, "Sender closed connection");
            } catch (Throwable t) {
                if (running && !closed.get()) {
                    Log.e(TAG, "Client handler failed", t);
                }
            } finally {
                audioPlayer.reset();
                close();
                synchronized (clientLock) {
                    if (client == this) {
                        client = null;
                    }
                }
                if (connected) {
                    postDisconnected();
                }
            }
        }
    }
}
