package com.lancast.screenlink.protocol;

/** One H.264 access unit, Annex-B byte stream. */
public final class VideoFrame {
    public final long ptsUs;
    public final boolean keyframe;
    public final byte[] data;

    public VideoFrame(long ptsUs, boolean keyframe, byte[] data) {
        this.ptsUs = ptsUs;
        this.keyframe = keyframe;
        this.data = data;
    }
}
