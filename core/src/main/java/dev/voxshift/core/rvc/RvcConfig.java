package dev.voxshift.core.rvc;

/** Streaming parameters. All times in milliseconds. */
public final class RvcConfig {
    /** New audio consumed (and produced) per step. Multiple of 20. */
    public final int blockMs;
    /** Past audio given to the models for context. Multiple of 20. */
    public final int contextMs;
    /** Future audio beyond the emitted region, so the models do not run out of input at the edge. >= 40. */
    public final int extraMs;
    /** Crossfade between consecutive blocks. */
    public final int crossfadeMs;
    /** Search range for the best crossfade alignment. */
    public final int searchMs;

    public RvcConfig(int blockMs, int contextMs, int extraMs, int crossfadeMs, int searchMs) {
        if (blockMs % 20 != 0 || contextMs % 20 != 0) throw new IllegalArgumentException("block and context must be multiples of 20 ms");
        if (extraMs < 40) throw new IllegalArgumentException("extra must be at least 40 ms");
        this.blockMs = blockMs;
        this.contextMs = contextMs;
        this.extraMs = extraMs;
        this.crossfadeMs = crossfadeMs;
        this.searchMs = searchMs;
    }

    /** Fixed algorithmic delay added by the look-ahead the models need. */
    public int delayMs() {
        // +20: the embedder's 400-sample window means the last 20 ms of a window yields no frame
        return ((extraMs + crossfadeMs + searchMs + 20 + 19) / 20) * 20;
    }

    public static final RvcConfig FAST = new RvcConfig(160, 320, 40, 20, 5);
    public static final RvcConfig BALANCED = new RvcConfig(240, 480, 60, 30, 8);
    public static final RvcConfig QUALITY = new RvcConfig(320, 800, 80, 40, 10);

    public static RvcConfig preset(int index) {
        switch (index) {
            case 0: return FAST;
            case 2: return QUALITY;
            default: return BALANCED;
        }
    }
}
