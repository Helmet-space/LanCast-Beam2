package com.lancast.screenlink.protocol;

/** Audio stream configuration. v1 uses interleaved 16-bit little-endian PCM. */
public final class AudioConfig {
    public static final int ENCODING_PCM16 = 1;

    public final int sampleRate;
    public final int channels;
    public final int encoding;

    public AudioConfig(int sampleRate, int channels, int encoding) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.encoding = encoding;
    }
}
