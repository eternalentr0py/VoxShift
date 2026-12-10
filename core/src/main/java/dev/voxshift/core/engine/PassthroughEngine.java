package dev.voxshift.core.engine;

/** Copies input to output. Used for wiring tests. */
public final class PassthroughEngine implements VoiceEngine {
    private final int rate;
    private final int block;

    public PassthroughEngine(int rate, int block) {
        this.rate = rate;
        this.block = block;
    }

    @Override public String name() { return "Passthrough"; }
    @Override public int sampleRate() { return rate; }
    @Override public int blockSize() { return block; }
    @Override public int latencySamples() { return 0; }

    @Override
    public void process(float[] in, float[] out) {
        System.arraycopy(in, 0, out, 0, block);
    }

    @Override public void setParam(String key, double value) {}
    @Override public void close() {}
}
