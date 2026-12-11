package com.lancast.screenlink.protocol;

/** One block of interleaved 16-bit little-endian PCM. */
public final class AudioFrame {
    public final long ptsUs;
    public final byte[] data;

    public AudioFrame(long ptsUs, byte[] data) {
        this.ptsUs = ptsUs;
        this.data = data;
    }
}
