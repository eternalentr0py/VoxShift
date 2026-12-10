package dev.voxshift.core.engine;

/**
 * Built-in test engine: a two-tap granular pitch shifter. It is NOT AI voice conversion; it exists
 * so the audio path can be checked end to end before an AI model or server is configured.
 */
public final class GranularPitchEngine implements VoiceEngine {
    private final int rate;
    private final int block;
    private final int win;
    private final float[] ring;
    private int w;
    private double phase;
    private volatile double ratio = 1.0;

    public GranularPitchEngine(int rate, int block, double semitones) {
        this.rate = rate;
        this.block = block;
        this.win = (int) (rate * 0.060);
        this.ring = new float[win + 16];
        setParam("pitch", semitones);
    }

    @Override public String name() { return "Test shifter"; }
    @Override public int sampleRate() { return rate; }
    @Override public int blockSize() { return block; }
    @Override public int latencySamples() { return win / 2; }

    @Override
    public void setParam(String key, double value) {
        if ("pitch".equals(key)) ratio = Math.pow(2.0, value / 12.0);
    }

    @Override
    public void process(float[] in, float[] out) {
        final double inc = (1.0 - ratio) / win;
        final int n = ring.length;
        for (int i = 0; i < block; i++) {
            ring[w] = in[i];
            phase += inc;
            phase -= Math.floor(phase);
            double y = 0;
            for (int tap = 0; tap < 2; tap++) {
                double p = phase + 0.5 * tap;
                p -= Math.floor(p);
                double delay = p * win + 2.0;
                double g = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * p);
                double rp = w - delay;
                int i0 = (int) Math.floor(rp);
                double fr = rp - i0;
                int a = ((i0 % n) + n) % n;
                int b = (a + 1) % n;
                y += g * (ring[a] * (1.0 - fr) + ring[b] * fr);
            }
            out[i] = (float) y;
            w = (w + 1) % n;
        }
    }

    @Override public void close() {}
}
