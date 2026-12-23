package dev.voxshift.core.rvc;

/** Content features from the embedder: frames x channels, row-major. */
public final class Embedding {
    public final float[] feats;
    public final int frames;
    public final int channels;

    public Embedding(float[] feats, int frames, int channels) {
        this.feats = feats;
        this.frames = frames;
        this.channels = channels;
    }
}
