package com.lancast.screenlink.sender;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import com.lancast.screenlink.protocol.Protocol;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sends a UDP broadcast probe and reports LanCast receivers on the same LAN.
 * Broadcast is best-effort; the UI always keeps a manual IP field as fallback.
 */
public final class DiscoveryClient {
    private static final String TAG = "LanCastDiscovery";

    public interface Callback {
        void onDevice(Device device);

        void onError(String message);
    }

    public static final class Device {
        public final String host;
        public final String name;
        public final int port;
        public final int width;
        public final int height;

        Device(String host, String name, int port, int width, int height) {
            this.host = host;
            this.name = name;
            this.port = port;
            this.width = width;
            this.height = height;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private Thread thread;
    private DatagramSocket socket;

    public void start(final Callback callback) {
        if (running) {
            return;
        }
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                scan(callback);
            }
        }, "LanCast-discovery-client");
        thread.start();
    }

    public void stop() {
        running = false;
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (Throwable ignored) {
        }
        socket = null;
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    private void scan(Callback callback) {
        Set<String> seen = new HashSet<String>();
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(300);
            byte[] query = Protocol.DISCOVER_QUERY.getBytes(Protocol.UTF8);
            List<InetAddress> broadcasts = broadcastAddresses();
            long nextProbe = 0L;

            while (running) {
                long now = System.currentTimeMillis();
                if (now >= nextProbe) {
                    for (InetAddress address : broadcasts) {
                        try {
                            socket.send(new DatagramPacket(query, query.length, address,
                                    Protocol.DEFAULT_DISCOVERY_PORT));
                        } catch (Throwable ignored) {
                        }
                    }
                    nextProbe = now + 900;
                }

                try {
                    DatagramPacket packet = new DatagramPacket(new byte[512], 512);
                    socket.setSoTimeout(250);
                    socket.receive(packet);
                    String offer = new String(packet.getData(), packet.getOffset(),
                            packet.getLength(), Protocol.UTF8).trim();
                    final Device device = parseOffer(offer, packet.getAddress().getHostAddress());
                    if (device != null) {
                        String key = device.host + ":" + device.port;
                        if (seen.add(key)) {
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (running) {
                                        callback.onDevice(device);
                                    }
                                }
                            });
                        }
                    }
                } catch (SocketTimeoutException ignored) {
                } catch (Throwable t) {
                    if (running) {
                        Log.w(TAG, "Discovery receive failed", t);
                    }
                }
            }
        } catch (Throwable t) {
            if (running) {
                Log.e(TAG, "Discovery failed", t);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (running) {
                            callback.onError("搜尋失敗: " + "無法建立 UDP socket");
                        }
                    }
                });
            }
        }
    }

    private static Device parseOffer(String offer, String host) {
        if (!offer.startsWith(Protocol.OFFER_PREFIX)) {
            return null;
        }
        String rest = offer.substring(Protocol.OFFER_PREFIX.length()).trim();
        String[] parts = rest.split("\\s+");
        if (parts.length < 4) {
            return null;
        }
        try {
            String name = new String(Base64.decode(parts[0],
                    Base64.URL_SAFE | Base64.NO_WRAP), Protocol.UTF8);
            int port = Integer.parseInt(parts[1]);
            int width = Integer.parseInt(parts[2]);
            int height = Integer.parseInt(parts[3]);
            return new Device(host, name, port, width, height);
        } catch (Throwable t) {
            return null;
        }
    }

    private static List<InetAddress> broadcastAddresses() {
        List<InetAddress> result = new ArrayList<InetAddress>();
        try {
            result.add(InetAddress.getByName("255.255.255.255"));
        } catch (Throwable ignored) {
        }
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (nif.isLoopback() || !nif.isUp()) {
                    continue;
                }
                for (InterfaceAddress address : nif.getInterfaceAddresses()) {
                    InetAddress broadcast = address.getBroadcast();
                    if (broadcast != null && !result.contains(broadcast)) {
                        result.add(broadcast);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }
}
