package dev.voxshift.core.engine;

import dev.voxshift.core.audio.Resampler;
import dev.voxshift.core.rvc.Embedding;
import dev.voxshift.core.rvc.RvcConfig;
import dev.voxshift.core.rvc.RvcMath;
import dev.voxshift.core.rvc.RvcModels;

import java.util.Arrays;

/**
 * Streaming RVC voice conversion. Every step takes one block of new audio, runs HuBERT, RMVPE and
 * the voice model over a window of [context | delay | block], cuts the part of the result that
 * belongs to the output stream and joins it to the previous block with a SOLA crossfade.
 *
 * Timeline (all in samples at the model's output rate): after step k the input has reached
 * (k+1)*B. The emitted block covers [k*B - D, (k+1)*B - D), where D is a fixed delay that gives the
 * models D samples of "future" to look at and room for the crossfade.
 */
public final class RvcEngine extends AsyncEngine {
    private final RvcModels models;
    private final boolean ownsModels;
    private final int rate;
    private final int B;      // block
    private final int C;      // context
    private final int D;      // output delay
    private final int X;      // crossfade
    private final int S;      // search
    private final float[] hist;
    private float[] tail;
    private volatile double semitones;
    private volatile long lastStepMs;
    private volatile long shortOutputs;
    private final int blockMs;

    public RvcEngine(RvcModels models, boolean ownsModels, RvcConfig cfg, int prefillBlocks, boolean failOpen) {
        super("On-device AI", models.outSampleRate(), cfg.blockMs * models.outSampleRate() / 1000, prefillBlocks, failOpen);
        this.models = models;
        this.ownsModels = ownsModels;
        this.rate = models.outSampleRate();
        this.blockMs = cfg.blockMs;
        this.B = cfg.blockMs * rate / 1000;
        this.C = cfg.contextMs * rate / 1000;
        this.X = cfg.crossfadeMs * rate / 1000;
        this.S = cfg.searchMs * rate / 1000;
        int dMs = cfg.delayMs(); // on the 20 ms frame grid, includes the embedder's lost last frame
        this.D = dMs * rate / 1000;
        this.hist = new float[C + D + B];
        startWorker();
    }

    /** Algorithmic delay of the emitted stream relative to the input, in samples. */
    public int delaySamples() {
        return D;
    }

    @Override
    public int latencySamples() {
        return super.latencySamples() + D;
    }

    @Override
    public void setParam(String key, double value) {
        if ("pitch".equals(key)) semitones = value;
    }

    public long lastStepMs() { return lastStepMs; }

    public long shortOutputs() { return shortOutputs; }

    @Override
    public String status() {
        String s = super.status();
        if (!"ok".equals(s)) return s;
        return "ok · " + lastStepMs + " of " + blockMs + " ms";
    }

    @Override
    protected float[] convert(float[] block) throws Exception {
        return step(block);
    }

    /** One streaming step. Public so tests and the benchmark can drive it directly. */
    public synchronized float[] step(float[] block) throws Exception {
        long t0 = System.nanoTime();
        System.arraycopy(hist, B, hist, 0, hist.length - B);
        System.arraycopy(block, 0, hist, hist.length - B, B);

        float[] a16 = to16k(hist);
        Embedding e = models.embed(a16);
        float[] f0 = null;
        long[] coarse = null;
        if (models.hasPitch()) {
            f0 = RvcMath.shift(models.pitch(a16), semitones);
            coarse = RvcMath.coarse(f0);
        }
        float[] feats = RvcMath.upsample2x(e.feats, e.frames, e.channels);
        int t = e.frames * 2;
        if (f0 != null) t = Math.min(t, f0.length);
        float[] featsT = feats.length == t * e.channels ? feats : Arrays.copyOf(feats, t * e.channels);
        float[] audio = models.synth(featsT, t, e.channels,
                coarse == null ? null : Arrays.copyOf(coarse, t),
                f0 == null ? null : Arrays.copyOf(f0, t), 0L);

        int need = B + X + S;
        float[] y = new float[need];
        int avail = Math.max(0, Math.min(need, audio.length - C));
        if (avail < need) shortOutputs++;
        System.arraycopy(audio, C, y, 0, avail);

        float[] out = new float[B];
        int s = 0;
        if (tail == null) {
            System.arraycopy(y, 0, out, 0, B);
        } else {
            s = bestOffset(tail, y);
            for (int i = 0; i < X; i++) {
                double w = 0.5 - 0.5 * Math.cos(Math.PI * (i + 0.5) / X);
                out[i] = (float) (tail[i] * (1.0 - w) + y[s + i] * w);
            }
            System.arraycopy(y, s + X, out, X, B - X);
        }
        tail = Arrays.copyOfRange(y, s + B, s + B + X);
        lastStepMs = (System.nanoTime() - t0) / 1_000_000L;
        return out;
    }

    /** Offset in [0, S] where y best lines up with the held-back tail of the previous block. */
    private int bestOffset(float[] tl, float[] y) {
        double tailEnergy = 0;
        for (int i = 0; i < X; i++) tailEnergy += (double) tl[i] * tl[i];
        if (tailEnergy < 1e-9) return 0;
        int best = 0;
        double bestScore = -Double.MAX_VALUE;
        for (int s = 0; s <= S; s++) {
            double dot = 0, en = 0;
            for (int i = 0; i < X; i++) {
                double v = y[s + i];
                dot += tl[i] * v;
                en += v * v;
            }
            double score = dot / Math.sqrt(en + 1e-9);
            if (score > bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    /** Resamples the window to 16 kHz, keeping time alignment exact. */
    private float[] to16k(float[] x) {
        if (rate == 16000) return x.clone();
        int outLen = (int) ((long) x.length * 16000 / rate);
        Resampler r = new Resampler(rate, 16000);
        float[] padded = Arrays.copyOf(x, x.length + r.delayInputSamples() + 8);
        float[] y = r.process(padded, 0, padded.length);
        return y.length == outLen ? y : Arrays.copyOf(y, outLen);
    }

    @Override
    protected void onWorkerClosed() {
        if (ownsModels) models.close();
    }
}
