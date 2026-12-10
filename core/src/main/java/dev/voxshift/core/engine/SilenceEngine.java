package dev.voxshift.core.engine;

import java.util.Arrays;

/**
 * Emits silence. Used when the selected engine cannot start (missing model, bad settings) so
 * that the user's real voice is never sent by accident.
 */
public final class SilenceEngine implements VoiceEngine {
    private final int rate;
    private final int block;
    private final String reason;

    public SilenceEngine(int rate, int block, String reason) {
        this.rate = rate;
        this.block = block;
        this.reason = reason;
    }

    @Override public String name() { return "Silence"; }
    @Override public int sampleRate() { return rate; }
    @Override public int blockSize() { return block; }
    @Override public int latencySamples() { return 0; }

    @Override
    public void process(float[] in, float[] out) {
        Arrays.fill(out, 0, block, 0f);
    }

    @Override public void setParam(String key, double value) {}
    @Override public String status() { return reason; }
    @Override public void close() {}
}
