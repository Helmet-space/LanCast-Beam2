package com.lancast.screenlink.util;

import android.content.Context;
import android.graphics.Point;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

public final class NetUtils {
    private NetUtils() {
    }

    public static List<String> localIpv4Addresses() {
        List<String> result = new ArrayList<String>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (nif.isLoopback() || !nif.isUp()) {
                    continue;
                }
                Enumeration<InetAddress> addresses = nif.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        String host = address.getHostAddress();
                        if (host != null && !result.contains(host)) {
                            result.add(host);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        Collections.sort(result, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return a.compareTo(b);
            }
        });
        return result;
    }

    public static String primaryIpv4() {
        List<String> all = localIpv4Addresses();
        for (String ip : all) {
            if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                return ip;
            }
        }
        return all.isEmpty() ? "0.0.0.0" : all.get(0);
    }

    public static int[] displaySize(Context context) {
        try {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            Display display = wm.getDefaultDisplay();
            DisplayMetrics metrics = new DisplayMetrics();
            if (Build.VERSION.SDK_INT >= 17) {
                display.getRealMetrics(metrics);
            } else {
                display.getMetrics(metrics);
            }
            return new int[]{metrics.widthPixels, metrics.heightPixels};
        } catch (Throwable t) {
            return new int[]{1280, 720};
        }
    }

    public static int displayDensity(Context context) {
        try {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics metrics = new DisplayMetrics();
            wm.getDefaultDisplay().getMetrics(metrics);
            return metrics.densityDpi;
        } catch (Throwable t) {
            return 160;
        }
    }

    /**
     * Fit the sender screen into the receiver's advertised limits, preserving aspect
     * and keeping both dimensions even. The result is also safe for H.264 level 3.1.
     */
    public static int[] fitCaptureSize(int screenW, int screenH, int maxDim, int maxPixels) {
        if (screenW <= 0 || screenH <= 0) {
            return new int[]{1280, 720};
        }
        if (maxDim < 160) {
            maxDim = 160;
        }
        if (maxDim > 4096) {
            maxDim = 4096;
        }
        if (maxPixels < 320 * 240) {
            maxPixels = 320 * 240;
        }
        double scale = 1.0;
        int longSide = Math.max(screenW, screenH);
        if (longSide > maxDim) {
            scale = maxDim / (double) longSide;
        }
        double pixels = (double) screenW * (double) screenH * scale * scale;
        if (pixels > maxPixels) {
            scale = scale * Math.sqrt(maxPixels / pixels);
        }
        int w = even((int) Math.floor(screenW * scale));
        int h = even((int) Math.floor(screenH * scale));
        w = Math.max(2, Math.min(w, maxDim));
        h = Math.max(2, Math.min(h, maxDim));
        while ((long) w * h > maxPixels && (w > 2 || h > 2)) {
            if (w >= h && w > 2) {
                w -= 2;
            } else if (h > 2) {
                h -= 2;
            } else {
                break;
            }
        }
        // H.264 Level 3.1 also caps the frame at 3600 macroblocks. Because encoder
        // dimensions need not be multiples of 16, pixel count alone is not enough.
        while (macroBlocks(w, h) > 3600 && (w > 2 || h > 2)) {
            if (w >= h && w > 2) {
                w -= 2;
            } else if (h > 2) {
                h -= 2;
            } else {
                break;
            }
        }
        return new int[]{w, h};
    }

    private static int macroBlocks(int w, int h) {
        return ((w + 15) / 16) * ((h + 15) / 16);
    }

    private static int even(int v) {
        return v <= 2 ? 2 : (v & ~1);
    }

    public static String deviceName() {
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (model.toLowerCase(Locale.ROOT).startsWith(manufacturer.toLowerCase(Locale.ROOT))) {
            return model;
        }
        return (manufacturer + " " + model).trim();
    }

    public static String joinAddresses(int port) {
        List<String> addresses = localIpv4Addresses();
        if (addresses.isEmpty()) {
            return "未取得局域網 IP";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < addresses.size(); i++) {
            if (i > 0) {
                sb.append("  |  ");
            }
            sb.append(addresses.get(i)).append(':').append(port);
        }
        return sb.toString();
    }

    public static Point screenPoint(Context context) {
        int[] size = displaySize(context);
        return new Point(size[0], size[1]);
    }
}
