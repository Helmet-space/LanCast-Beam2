package com.lancast.screenlink.receiver;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;

import com.lancast.screenlink.protocol.VideoConfig;
import com.lancast.screenlink.protocol.VideoFrame;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Owns a MediaCodec decoder on a dedicated thread. On API 17 all codec calls must be
 * made from one thread, and the getInputBuffers()/releaseOutputBuffer(index) API must
 * be used instead of the API 21 getInputBuffer()/getOutputBuffer() helpers.
 */
public final class VideoDecoder implements Runnable {
    private static final String TAG = "LanCastDecoder";

    public interface Listener {
        void onVideoSize(int width, int height);

        void onDecoderError(String message);
    }

    private static final int CMD_CONFIG = 1;
    private static final int CMD_VIDEO = 2;
    private static final int CMD_SURFACE = 3;
    private static final int CMD_RESET = 4;
    private static final int CMD_QUIT = 5;

    private final ArrayBlockingQueue<Command> queue = new ArrayBlockingQueue<Command>(48);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Thread thread;
    private volatile boolean running = true;
    private volatile boolean hasConfig;
    private volatile boolean waitingKeyframe = true;
    private volatile Listener listener;

    private VideoConfig config;
    private Surface surface;
    private MediaCodec codec;
    private ByteBuffer[] inputBuffers;
    private final MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();

    public VideoDecoder(Listener listener) {
        this.listener = listener;
        thread = new Thread(this, "LanCast-video-decoder");
        thread.start();
    }

    public void setSurface(Surface surface) {
        offerControl(new Command(CMD_SURFACE, surface, null, null));
    }

    public void configure(int width, int height, byte[] csd0, byte[] csd1) {
        VideoConfig cfg = new VideoConfig(width, height, csd0, csd1);
        hasConfig = true;
        offerControl(new Command(CMD_CONFIG, null, cfg, null));
    }

    public void queueVideo(byte[] data, long ptsUs, boolean keyframe) {
        if (!hasConfig || data == null || data.length == 0) {
            return;
        }
        if (waitingKeyframe) {
            if (!keyframe) {
                return;
            }
            waitingKeyframe = false;
        }
        if (!queue.offer(new Command(CMD_VIDEO, null, null, new VideoFrame(ptsUs, keyframe, data)))) {
            // The decoder is behind. Drop queued video (but keep config/surface
            // commands) and wait for the next keyframe.
            dropQueuedVideo();
            waitingKeyframe = true;
            if (keyframe) {
                if (queue.offer(new Command(CMD_VIDEO, null, null,
                        new VideoFrame(ptsUs, true, data)))) {
                    waitingKeyframe = false;
                }
            }
        }
    }

    public void reset() {
        offerControl(new Command(CMD_RESET, null, null, null));
    }

    public void release() {
        running = false;
        listener = null;
        thread.interrupt();
        try {
            thread.join(1200);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void offerControl(Command command) {
        if (!queue.offer(command)) {
            dropQueuedVideo();
            queue.offer(command);
        }
    }

    private void dropQueuedVideo() {
        ArrayList<Command> keep = new ArrayList<Command>();
        queue.drainTo(keep);
        for (int i = 0; i < keep.size(); i++) {
            Command command = keep.get(i);
            if (command.type != CMD_VIDEO) {
                queue.offer(command);
            }
        }
    }

    @Override
    public void run() {
        try {
            while (running) {
                Command command = queue.poll(500, TimeUnit.MILLISECONDS);
                if (command == null) {
                    continue;
                }
                switch (command.type) {
                    case CMD_CONFIG:
                        config = command.config;
                        restartCodec();
                        break;
                    case CMD_SURFACE:
                        surface = command.surface;
                        restartCodec();
                        break;
                    case CMD_VIDEO:
                        feed(command.frame);
                        break;
                    case CMD_RESET:
                        releaseCodec();
                        waitingKeyframe = true;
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
            Log.e(TAG, "Decoder loop failed", t);
            notifyError("解碼執行緒異常: " + t.getMessage());
        } finally {
            releaseCodec();
        }
    }

    private void restartCodec() {
        releaseCodec();
        if (!running || surface == null || !surface.isValid() || config == null
                || config.csd0 == null || config.csd0.length == 0) {
            return;
        }
        try {
            MediaFormat format = MediaFormat.createVideoFormat("video/avc", config.width, config.height);
            format.setByteBuffer("csd-0", ByteBuffer.wrap(config.csd0));
            if (config.csd1 != null && config.csd1.length > 0) {
                format.setByteBuffer("csd-1", ByteBuffer.wrap(config.csd1));
            }
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 1024);
            codec = MediaCodec.createDecoderByType("video/avc");
            codec.configure(format, surface, null, 0);
            codec.start();
            inputBuffers = codec.getInputBuffers();
            waitingKeyframe = true;
            notifySize(config.width, config.height);
            Log.i(TAG, "Decoder started " + config.width + "x" + config.height);
        } catch (Throwable t) {
            Log.e(TAG, "Cannot start decoder", t);
            releaseCodec();
            notifyError("無法啟動 H.264 解碼器: " + t.getMessage());
        }
    }

    private void feed(VideoFrame frame) {
        if (codec == null) {
            return;
        }
        if (waitingKeyframe) {
            if (!frame.keyframe) {
                return;
            }
            waitingKeyframe = false;
        }
        int inputIndex;
        try {
            inputIndex = codec.dequeueInputBuffer(10000);
        } catch (Throwable t) {
            Log.e(TAG, "dequeueInputBuffer failed", t);
            releaseCodec();
            return;
        }
        if (inputIndex < 0) {
            waitingKeyframe = true;
            return;
        }
        try {
            ByteBuffer input = inputBuffers[inputIndex];
            if (input == null || frame.data.length > input.capacity()) {
                waitingKeyframe = true;
                codec.queueInputBuffer(inputIndex, 0, 0, frame.ptsUs, 0);
                return;
            }
            input.clear();
            input.put(frame.data);
            codec.queueInputBuffer(inputIndex, 0, frame.data.length, frame.ptsUs, 0);
        } catch (Throwable t) {
            Log.e(TAG, "queueInputBuffer failed", t);
            releaseCodec();
            return;
        }
        drainOutput();
    }

    private void drainOutput() {
        if (codec == null) {
            return;
        }
        while (running) {
            int outputIndex;
            try {
                outputIndex = codec.dequeueOutputBuffer(bufferInfo, 0);
            } catch (Throwable t) {
                Log.e(TAG, "dequeueOutputBuffer failed", t);
                releaseCodec();
                return;
            }
            if (outputIndex >= 0) {
                try {
                    codec.releaseOutputBuffer(outputIndex, true);
                } catch (Throwable t) {
                    Log.e(TAG, "releaseOutputBuffer failed", t);
                    releaseCodec();
                    return;
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                try {
                    MediaFormat out = codec.getOutputFormat();
                    int w = out.getInteger(MediaFormat.KEY_WIDTH);
                    int h = out.getInteger(MediaFormat.KEY_HEIGHT);
                    if (w > 0 && h > 0) {
                        notifySize(w, h);
                    }
                } catch (Throwable ignored) {
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                // Deprecated after API 21, harmless on API 17.
            } else {
                break;
            }
        }
    }

    private void releaseCodec() {
        if (codec != null) {
            try {
                codec.stop();
            } catch (Throwable ignored) {
            }
            try {
                codec.release();
            } catch (Throwable ignored) {
            }
            codec = null;
            inputBuffers = null;
        }
    }

    private void notifySize(final int width, final int height) {
        final Listener l = listener;
        if (l == null) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener current = listener;
                if (current != null) {
                    current.onVideoSize(width, height);
                }
            }
        });
    }

    private void notifyError(final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener current = listener;
                if (current != null) {
                    current.onDecoderError(message);
                }
            }
        });
    }

    private static final class Command {
        final int type;
        final Surface surface;
        final VideoConfig config;
        final VideoFrame frame;

        Command(int type, Surface surface, VideoConfig config, VideoFrame frame) {
            this.type = type;
            this.surface = surface;
            this.config = config;
            this.frame = frame;
        }
    }
}
