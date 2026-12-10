package dev.voxshift.core.audio;

import java.util.Arrays;

/**
 * Streaming band-limited resampler (Blackman-windowed sinc, table driven).
 * Feed it arbitrary chunk sizes; the output is independent of how the input was chunked.
 * Algorithmic delay is {@code half} input samples.
 */
public final class Resampler {
    private static final int RES = 256; // kernel table points per input sample

    private final double step;   // input samples consumed per output sample
    private final int half;      // kernel half width in input samples
    private final float[] table; // kernel for x in [0, half]
    private float[] buf;
    private int len;
    private double pos;          // buf index of the centre of the next output sample

    public Resampler(int inRate, int outRate) {
        this(inRate, outRate, 24);
    }

    public Resampler(int inRate, int outRate, int half) {
        if (inRate <= 0 || outRate <= 0 || half < 2) throw new IllegalArgumentException();
        this.step = (double) inRate / outRate;
        this.half = half;
        double cutoff = Math.min(1.0, (double) outRate / inRate) * 0.97;
        table = new float[half * RES + 2];
        for (int i = 0; i < table.length; i++) {
            double x = (double) i / RES;
            double w = 0;
            if (x < half) {
                double a = Math.PI * x / half;
                w = 0.42 + 0.5 * Math.cos(a) + 0.08 * Math.cos(2 * a);
            }
            double s = (x == 0) ? cutoff : Math.sin(Math.PI * cutoff * x) / (Math.PI * x);
            table[i] = (float) (s * w);
        }
        buf = new float[half + 4096];
        len = half; // zero history
        pos = half;
    }

    public int delayInputSamples() {
        return half;
    }

    public float[] process(float[] in, int off, int n) {
        if (n > 0) {
            if (len + n > buf.length) buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + n));
            System.arraycopy(in, off, buf, len, n);
            len += n;
        }
        int cap = (int) Math.max(0, Math.ceil((len - half - pos) / step)) + 2;
        float[] out = new float[cap];
        int m = 0;
        while (true) {
            int c = (int) Math.floor(pos);
            if (c + half >= len) break;
            double acc = 0;
            for (int i = c - half + 1; i <= c + half; i++) {
                double t = Math.abs(pos - i) * RES;
                int ti = (int) t;
                double tf = t - ti;
                acc += buf[i] * (table[ti] + (table[ti + 1] - table[ti]) * tf);
            }
            if (m == out.length) out = Arrays.copyOf(out, out.length * 2);
            out[m++] = (float) acc;
            pos += step;
        }
        int keepFrom = (int) Math.floor(pos) - half;
        if (keepFrom > 0) {
            System.arraycopy(buf, keepFrom, buf, 0, len - keepFrom);
            len -= keepFrom;
            pos -= keepFrom;
        }
        return m == out.length ? out : Arrays.copyOf(out, m);
    }
}
