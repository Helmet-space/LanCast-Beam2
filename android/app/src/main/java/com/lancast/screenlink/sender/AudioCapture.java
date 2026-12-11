package com.lancast.screenlink.sender;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Captures other apps' media/game playback with AudioPlaybackCapture (API 29+).
 *
 * This is deliberately capture of *playback*, not the microphone: on most devices the
 * captured PCM is taken before the speaker/volume stage, so the receiver can still hear
 * the sender's media even when the sender's output is muted. Apps can opt out of playback
 * capture, and some OEM audio policies differ; see docs/PROTOCOL.md.
 *
 * v1 sends interleaved PCM16LE, 44.1 kHz stereo (about 1.4 Mbps). That keeps the
 * Android 4.2 receiver decoder-free and avoids AAC vendor quirks.
 */
@SuppressLint("MissingPermission")
@TargetApi(29)
public final class AudioCapture {
    private static final String TAG = "LanCastAudioCapture";
    private static final int SAMPLE_RATE = 44100;
    private static final int CHANNELS = 2;

    public interface Listener {
        void onAudioStarted();

        void onAudioError(String message);
    }

    private final MediaProjection projection;
    private final StreamWriter writer;
    private final Listener listener;
    private volatile boolean running;
    private AudioRecord record;
    private Thread thread;

    public AudioCapture(MediaProjection projection, StreamWriter writer, Listener listener) {
        this.projection = projection;
        this.writer = writer;
        this.listener = listener;
    }

    /** Returns false if playback capture is unavailable; video should continue. */
    public boolean start() {
        if (Build.VERSION.SDK_INT < 29) {
            return false;
        }
        try {
            AudioPlaybackCaptureConfiguration captureConfig =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .addMatchingUsage(AudioAttributes.USAGE_ASSISTANT)
                            .build();
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build();
            int minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuffer <= 0) {
                minBuffer = 4096;
            }
            int bufferSize = Math.max(minBuffer * 2, 8192);
            AudioRecord newRecord = new AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setAudioPlaybackCaptureConfig(captureConfig)
                    .build();
            if (newRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                try {
                    newRecord.release();
                } catch (Throwable ignored) {
                }
                onError("AudioRecord 初始化失敗（此裝置可能不支援播放擷取）");
                return false;
            }
            record = newRecord;
            writer.sendAudioConfig(SAMPLE_RATE, CHANNELS);
            newRecord.startRecording();
            if (newRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                onError("無法開始擷取播放音訊");
                releaseRecord();
                return false;
            }
            running = true;
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    readLoop();
                }
            }, "LanCast-audio-capture");
            thread.start();
            onStarted();
            Log.i(TAG, "Playback audio capture started: " + SAMPLE_RATE
                    + "Hz/" + CHANNELS + "ch PCM16");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Cannot start playback capture", t);
            onError("音訊擷取不可用: " + t.getMessage());
            releaseRecord();
            return false;
        }
    }

    public void stop() {
        running = false;
        releaseRecord();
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
    }

    private void readLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        } catch (Throwable ignored) {
        }
        short[] pcm = new short[2048];
        while (running && !Thread.currentThread().isInterrupted()) {
            int read;
            try {
                read = record.read(pcm, 0, pcm.length);
            } catch (Throwable t) {
                if (running) {
                    Log.e(TAG, "AudioRecord.read failed", t);
                    onError("音訊讀取失敗: " + t.getMessage());
                }
                return;
            }
            if (read < 0) {
                if (running) {
                    onError("音訊讀取錯誤: " + read);
                }
                return;
            }
            if (read == 0) {
                continue;
            }
            byte[] bytes = new byte[read * 2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer().put(pcm, 0, read);
            writer.sendAudio(bytes, SystemClock.elapsedRealtimeNanos() / 1000L);
        }
    }

    private void releaseRecord() {
        AudioRecord old = record;
        record = null;
        if (old != null) {
            try {
                if (old.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    old.stop();
                }
            } catch (Throwable ignored) {
            }
            try {
                old.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private void onStarted() {
        try {
            listener.onAudioStarted();
        } catch (Throwable ignored) {
        }
    }

    private void onError(String message) {
        try {
            listener.onAudioError(message);
        } catch (Throwable ignored) {
        }
    }
}
