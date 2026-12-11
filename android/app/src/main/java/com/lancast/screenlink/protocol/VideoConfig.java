package com.lancast.screenlink.protocol;

/** Codec configuration carried before the first video access unit. */
public final class VideoConfig {
    public final int width;
    public final int height;
    public final byte[] csd0;
    public final byte[] csd1;

    public VideoConfig(int width, int height, byte[] csd0, byte[] csd1) {
        this.width = width;
        this.height = height;
        this.csd0 = csd0;
        this.csd1 = csd1;
    }
}
