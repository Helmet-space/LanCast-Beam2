package com.lancast.screenlink.receiver;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.util.Log;

import com.lancast.screenlink.protocol.AudioConfig;
import com.lancast.screenlink.protocol.AudioFrame;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Plays the sender's PCM16LE audio on the receiver. Android 4.2 has no reliable
 * low-latency audio API, so a normal STREAM_MUSIC AudioTrack is used. The receiver's
 * own volume is independent from the sender's mute state.
 */
public final class AudioPlayer implements Runnable {
    private static final String TAG = "LanCastAudioPlayer";
    private static final int CMD_CONFIG = 1;
    private static final int CMD_AUDIO = 2;
    private static final int CMD_RESET = 3;
    private static final int CMD_QUIT = 4;

    private final ArrayBlockingQueue<Command> queue = new ArrayBlockingQueue<Command>(64);
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final Thread thread;
    private volatile boolean configured;

    private AudioTrack track;

    public AudioPlayer() {
        thread = new Thread(this, "LanCast-audio-player");
        thread.start();
    }

    public void configure(AudioConfig config) {
        if (config == null || config.encoding != AudioConfig.ENCODING_PCM16) {
            return;
        }
        configured = true;
        offerControl(new Command(CMD_CONFIG, config, null));
    }

    public void queueAudio(AudioFrame frame) {
        if (!configured || frame == null || frame.data.length == 0) {
            return;
        }
        Command command = new Command(CMD_AUDIO, null, frame.data);
        if (!queue.offer(command)) {
            // Keep the newest audio; a gap is less harmful than seconds of latency.
            queue.poll();
            queue.offer(command);
        }
    }

    public void reset() {
        configured = false;
        queue.clear();
        queue.offer(new Command(CMD_RESET, null, null));
    }

    public void release() {
        running.set(false);
        queue.clear();
        queue.offer(new Command(CMD_QUIT, null, null));
        thread.interrupt();
        try {
            thread.join(800);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void offerControl(Command command) {
        if (!queue.offer(command)) {
            queue.clear();
            queue.offer(command);
        }
    }

    @Override
    public void run() {
        try {
            while (running.get()) {
                Command command = queue.poll(500, TimeUnit.MILLISECONDS);
                if (command == null) {
                    continue;
                }
                switch (command.type) {
                    case CMD_CONFIG:
                        releaseTrack();
                        track = createTrack(command.config);
                        break;
                    case CMD_AUDIO:
                        writeAudio(command.data);
                        break;
                    case CMD_RESET:
                        releaseTrack();
                        break;
                    case CMD_QUIT:
                        return;
                    default:
                        break;
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            Log.e(TAG, "Audio player loop failed", t);
        } finally {
            releaseTrack();
        }
    }

    private AudioTrack createTrack(AudioConfig config) {
        int channelConfig = config.channels == 1
                ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int minBuffer = AudioTrack.getMinBufferSize(config.sampleRate, channelConfig,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            minBuffer = 4096;
        }
        int bufferSize = Math.max(minBuffer * 2,
                config.sampleRate * config.channels * 2 / 5);
        try {
            AudioTrack newTrack = new AudioTrack(AudioManager.STREAM_MUSIC,
                    config.sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize, AudioTrack.MODE_STREAM);
            if (newTrack.getState() != AudioTrack.STATE_INITIALIZED) {
                newTrack.release();
                Log.w(TAG, "AudioTrack did not initialize");
                return null;
            }
            newTrack.play();
            Log.i(TAG, "AudioTrack " + config.sampleRate + "Hz/" + config.channels
                    + "ch buffer=" + bufferSize);
            return newTrack;
        } catch (Throwable t) {
            Log.e(TAG, "Cannot create AudioTrack", t);
            return null;
        }
    }

    private void writeAudio(byte[] data) {
        AudioTrack current = track;
        if (current == null) {
            return;
        }
        try {
            int offset = 0;
            while (offset < data.length && running.get()) {
                int written = current.write(data, offset, data.length - offset);
                if (written <= 0) {
                    Log.w(TAG, "AudioTrack.write returned " + written);
                    return;
                }
                offset += written;
            }
        } catch (Throwable t) {
            Log.e(TAG, "AudioTrack.write failed", t);
            releaseTrack();
        }
    }

    private void releaseTrack() {
        AudioTrack old = track;
        track = null;
        if (old != null) {
            try {
                old.pause();
            } catch (Throwable ignored) {
            }
            try {
                old.flush();
            } catch (Throwable ignored) {
            }
            try {
                old.stop();
            } catch (Throwable ignored) {
            }
            try {
                old.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class Command {
        final int type;
        final AudioConfig config;
        final byte[] data;

        Command(int type, AudioConfig config, byte[] data) {
            this.type = type;
            this.config = config;
            this.data = data;
        }
    }
}
