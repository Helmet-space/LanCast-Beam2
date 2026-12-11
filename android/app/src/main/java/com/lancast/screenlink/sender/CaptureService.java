package com.lancast.screenlink.sender;

import android.annotation.TargetApi;
import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import com.lancast.screenlink.util.NetUtils;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Android 14+ sender pipeline:
 *   foreground service (mediaProjection type) -> MediaProjection -> VirtualDisplay
 *   -> MediaCodec H.264 surface encoder -> TCP writer.
 *
 * Android 14 requires the foreground service to be running before getMediaProjection()
 * and requires a registered MediaProjection.Callback before createVirtualDisplay().
 */
@TargetApi(21)
public final class CaptureService extends Service {
    private static final String TAG = "LanCastCapture";
    private static final String CHANNEL_ID = "lancast_capture";
    private static final int NOTIFICATION_ID = 47821;

    public static final String ACTION_START = "com.lancast.screenlink.action.START_CAPTURE";
    public static final String ACTION_STOP = "com.lancast.screenlink.action.STOP_CAPTURE";
    public static final String ACTION_STATE = "com.lancast.screenlink.action.CAPTURE_STATE";

    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_MESSAGE = "message";

    public static final String STATE_CONNECTING = "connecting";
    public static final String STATE_STREAMING = "streaming";
    public static final String STATE_STOPPED = "stopped";
    public static final String STATE_ERROR = "error";

    private static volatile boolean sRunning;

    private volatile boolean running;
    private volatile StreamWriter writer;
    private Thread captureThread;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private MediaCodec encoder;
    private volatile AudioCapture audioCapture;
    private Surface inputSurface;
    private final Object cleanupLock = new Object();

    private String host;
    private int port;
    private int resultCode;
    private Intent resultData;
    private volatile boolean cleaned;

    public static boolean isRunning() {
        return sRunning;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            requestStop("使用者停止投屏");
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action)) {
            return START_NOT_STICKY;
        }
        if (sRunning) {
            return START_NOT_STICKY;
        }

        host = intent.getStringExtra(EXTRA_HOST);
        port = intent.getIntExtra(EXTRA_PORT, 47821);
        resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        try {
            resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        } catch (Throwable t) {
            resultData = null;
        }
        if (host == null || host.trim().length() == 0 || port <= 0 || port > 65535
                || resultCode != Activity.RESULT_OK || resultData == null) {
            broadcastState(STATE_ERROR, "啟動參數不完整，請重新開始投屏");
            stopSelf();
            return START_NOT_STICKY;
        }

        sRunning = true;
        running = true;
        try {
            startForegroundCompat("正在連線 " + host + ":" + port);
        } catch (Throwable t) {
            Log.e(TAG, "startForeground failed", t);
            sRunning = false;
            running = false;
            broadcastState(STATE_ERROR, "無法啟動前景服務: " + t.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }

        captureThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runCapture();
            }
        }, "LanCast-capture");
        captureThread.start();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        StreamWriter w = writer;
        if (w != null) {
            w.close();
        }
        Thread t = captureThread;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(1200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        cleanup();
        super.onDestroy();
    }

    private void runCapture() {
        try {
            broadcastState(STATE_CONNECTING, "正在連線 " + host + ":" + port);
            StreamWriter w = new StreamWriter(host, port, new StreamWriter.Listener() {
                @Override
                public void onError(String message) {
                    broadcastState(STATE_ERROR, message);
                    requestStop(message);
                }

                @Override
                public void onDisconnected() {
                    requestStop("接收端已中斷");
                }
            });
            writer = w;
            w.connect();

            broadcastState(STATE_CONNECTING, "已連線，正在取得螢幕錄製權限");
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (manager == null) {
                throw new IOException("系統不支援 MediaProjection");
            }
            projection = manager.getMediaProjection(resultCode, resultData);
            if (projection == null) {
                throw new IOException("螢幕錄製授權已失效，請重新開始投屏");
            }
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    if (sRunning) {
                        broadcastState(STATE_ERROR, "系統已停止螢幕錄製");
                        requestStop("系統已停止螢幕錄製");
                    }
                }
            }, new Handler(Looper.getMainLooper()));

            int[] screen = NetUtils.displaySize(this);
            int[] size = NetUtils.fitCaptureSize(screen[0], screen[1],
                    w.getMaxDim(), w.getMaxPixels());
            int density = NetUtils.displayDensity(this);
            startEncoder(projection, size[0], size[1], density);
            w.start();
            broadcastState(STATE_STREAMING, "正在投屏 " + size[0] + "x" + size[1]
                    + " 到 " + host);
            startAudioCapture(projection, w);
            drainEncoder(w, size[0], size[1]);
        } catch (Throwable t) {
            if (running) {
                Log.e(TAG, "Capture failed", t);
                broadcastState(STATE_ERROR, "投屏失敗: " + t.getMessage());
            }
        } finally {
            cleanup();
            broadcastState(STATE_STOPPED, "投屏已停止");
            stopSelf();
        }
    }

    @TargetApi(29)
    private void startAudioCapture(MediaProjection projection, StreamWriter writer) {
        if (Build.VERSION.SDK_INT < 29) {
            broadcastState(STATE_STREAMING, "正在投屏（此系統版本不支援音訊）");
            return;
        }
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            Log.i(TAG, "RECORD_AUDIO not granted; video-only");
            broadcastState(STATE_STREAMING, "正在投屏（未授權錄音，無聲）");
            return;
        }
        AudioCapture capture = new AudioCapture(projection, writer, new AudioCapture.Listener() {
            @Override
            public void onAudioStarted() {
                if (running) {
                    broadcastState(STATE_STREAMING, "正在投屏（含音訊）");
                }
            }

            @Override
            public void onAudioError(String message) {
                Log.w(TAG, "Audio capture: " + message);
                if (running) {
                    broadcastState(STATE_STREAMING, "正在投屏（音訊不可用）");
                }
            }
        });
        if (capture.start()) {
            audioCapture = capture;
        }
    }

    private void startEncoder(MediaProjection projection, int width, int height, int density)
            throws IOException {
        MediaFormat format = buildFormat(width, height, true);
        MediaCodec codec = MediaCodec.createEncoderByType("video/avc");
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (Throwable first) {
            // Some vendor encoders reject an explicit baseline/level pair. Retry with
            // only the mandatory keys; the receiver will still accept the stream.
            Log.w(TAG, "Encoder rejected baseline format, retrying defaults", first);
            try {
                codec.release();
            } catch (Throwable ignored) {
            }
            format = buildFormat(width, height, false);
            codec = MediaCodec.createEncoderByType("video/avc");
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        inputSurface = codec.createInputSurface();
        codec.start();
        encoder = codec;
        virtualDisplay = projection.createVirtualDisplay("LanCast",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface, null, null);
        Log.i(TAG, "Encoder started " + width + "x" + height);
    }

    private MediaFormat buildFormat(int width, int height, boolean withProfile) {
        MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        int bitrate = Math.min(6_000_000, Math.max(1_500_000, width * height * 4));
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        if (withProfile) {
            try {
                format.setInteger(MediaFormat.KEY_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
                format.setInteger("level",
                        MediaCodecInfo.CodecProfileLevel.AVCLevel31);
            } catch (Throwable ignored) {
            }
        }
        return format;
    }

    private void drainEncoder(StreamWriter writer, int width, int height) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean configSent = false;
        long lastKeyRequest = 0L;
        int frames = 0;

        while (running) {
            try {
                if (writer.consumeKeyframeRequest()
                        && SystemClock.elapsedRealtime() - lastKeyRequest > 250) {
                    requestSyncFrame();
                    lastKeyRequest = SystemClock.elapsedRealtime();
                }

                int index = encoder.dequeueOutputBuffer(info, 10000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFormat = encoder.getOutputFormat();
                    byte[] a = toBytes(outFormat.getByteBuffer("csd-0"));
                    byte[] b = toBytes(outFormat.getByteBuffer("csd-1"));
                    if (a != null && a.length > 0) {
                        a = ensureAnnexB(a);
                        b = ensureAnnexB(b);
                        writer.sendConfig(width, height, a, b);
                        configSent = true;
                    } else {
                        configSent = false;
                    }
                } else if (index >= 0) {
                    ByteBuffer buffer = encoder.getOutputBuffer(index);
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset);
                        buffer.limit(info.offset + info.size);
                        byte[] data = new byte[info.size];
                        buffer.get(data);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            byte[] sps = findNal(data, 7);
                            byte[] pps = findNal(data, 8);
                            if (sps != null && pps != null) {
                                writer.sendConfig(width, height, sps, pps);
                                configSent = true;
                            }
                            encoder.releaseOutputBuffer(index, false);
                            continue;
                        }
                        boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                        if (key && !configSent) {
                            byte[] sps = findNal(data, 7);
                            byte[] pps = findNal(data, 8);
                            if (sps != null && pps != null) {
                                writer.sendConfig(width, height, sps, pps);
                                configSent = true;
                            }
                        }
                        writer.sendVideo(data, info.presentationTimeUs, key);
                        frames++;
                        if (frames == 1) {
                            Log.i(TAG, "First encoded frame, key=" + key + " size=" + data.length);
                        }
                    }
                    encoder.releaseOutputBuffer(index, false);
                } else if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    // No output yet; loop and service keyframe requests.
                }
            } catch (IllegalStateException e) {
                if (running) {
                    Log.e(TAG, "Encoder state error", e);
                    broadcastState(STATE_ERROR, "編碼器異常: " + e.getMessage());
                }
                return;
            } catch (Throwable t) {
                if (running) {
                    Log.e(TAG, "Encoder loop error", t);
                    broadcastState(STATE_ERROR, "編碼失敗: " + t.getMessage());
                }
                return;
            }
        }
    }

    private void requestSyncFrame() {
        try {
            Bundle params = new Bundle();
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            encoder.setParameters(params);
        } catch (Throwable t) {
            Log.w(TAG, "requestSyncFrame failed", t);
        }
    }

    private static byte[] toBytes(ByteBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        ByteBuffer copy = buffer.duplicate();
        byte[] out = new byte[copy.remaining()];
        copy.get(out);
        return out;
    }

    private static byte[] ensureAnnexB(byte[] data) {
        if (data == null || data.length == 0) {
            return data;
        }
        if (startsWithStartCode(data)) {
            return data;
        }
        byte[] out = new byte[data.length + 4];
        out[0] = 0;
        out[1] = 0;
        out[2] = 0;
        out[3] = 1;
        System.arraycopy(data, 0, out, 4, data.length);
        return out;
    }

    private static boolean startsWithStartCode(byte[] data) {
        if (data.length >= 4 && data[0] == 0 && data[1] == 0 && data[2] == 0 && data[3] == 1) {
            return true;
        }
        return data.length >= 3 && data[0] == 0 && data[1] == 0 && data[2] == 1;
    }

    /**
     * Extract one Annex-B NAL unit of the requested type from an access unit.
     * Used only if the encoder never reports csd-0/csd-1 in its output format.
     */
    private static byte[] findNal(byte[] data, int targetType) {
        int i = 0;
        while (i + 3 < data.length) {
            int startCode = startCodeLength(data, i);
            if (startCode == 0) {
                i++;
                continue;
            }
            int nalStart = i + startCode;
            if (nalStart >= data.length) {
                break;
            }
            int next = findNextStartCode(data, nalStart);
            int end = next < 0 ? data.length : next;
            int type = data[nalStart] & 0x1f;
            if (type == targetType) {
                byte[] out = new byte[end - i];
                System.arraycopy(data, i, out, 0, out.length);
                return out;
            }
            i = end;
        }
        return null;
    }

    private static int findNextStartCode(byte[] data, int from) {
        for (int i = from; i + 2 < data.length; i++) {
            if (startCodeLength(data, i) > 0) {
                return i;
            }
        }
        return -1;
    }

    private static int startCodeLength(byte[] data, int i) {
        if (i + 3 < data.length && data[i] == 0 && data[i + 1] == 0
                && data[i + 2] == 0 && data[i + 3] == 1) {
            return 4;
        }
        if (i + 2 < data.length && data[i] == 0 && data[i + 1] == 0
                && data[i + 2] == 1) {
            return 3;
        }
        return 0;
    }

    private void requestStop(String message) {
        if (!sRunning && !running) {
            stopSelf();
            return;
        }
        running = false;
        StreamWriter w = writer;
        if (w != null) {
            w.close();
        }
        Thread t = captureThread;
        if (t != null) {
            t.interrupt();
        }
        broadcastState(STATE_STOPPED, message);
        stopSelf();
    }

    private void cleanup() {
        synchronized (cleanupLock) {
            if (cleaned) {
                return;
            }
            cleaned = true;
        }
        running = false;
        sRunning = false;

        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Throwable ignored) {
            }
            virtualDisplay = null;
        }
        if (encoder != null) {
            try {
                encoder.stop();
            } catch (Throwable ignored) {
            }
            try {
                encoder.release();
            } catch (Throwable ignored) {
            }
            encoder = null;
        }
        AudioCapture capture = audioCapture;
        audioCapture = null;
        if (capture != null) {
            capture.stop();
        }
        if (inputSurface != null) {
            try {
                inputSurface.release();
            } catch (Throwable ignored) {
            }
            inputSurface = null;
        }
        if (projection != null) {
            try {
                projection.stop();
            } catch (Throwable ignored) {
            }
            projection = null;
        }
        StreamWriter w = writer;
        if (w != null) {
            w.close();
        }
        writer = null;
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
    }

    private void startForegroundCompat(String text) {
        Notification notification = buildNotification(text);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification(String text) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        "LanCast 投屏", NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("局域網投屏執行狀態");
                channel.setShowBadge(false);
                nm.createNotificationChannel(channel);
            }
        }
        Intent openIntent = new Intent(this, SenderActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent, flags);

        Intent stopIntent = new Intent(this, CaptureService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(this, 1, stopIntent, flags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("LanCast 局域網投屏")
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopPendingIntent)
                .build();
    }

    private void updateNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, buildNotification(text));
            }
        } catch (Throwable ignored) {
        }
    }

    private void broadcastState(String state, String message) {
        if (STATE_STREAMING.equals(state) || STATE_CONNECTING.equals(state)) {
            updateNotification(message);
        }
        Intent intent = new Intent(ACTION_STATE);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_STATE, state);
        intent.putExtra(EXTRA_MESSAGE, message);
        sendBroadcast(intent);
    }
}
