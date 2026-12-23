package dev.voxshift.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voxshift.core.engine.RvcEngine;
import dev.voxshift.core.rvc.Embedding;
import dev.voxshift.core.rvc.RvcConfig;
import dev.voxshift.core.rvc.RvcMath;
import dev.voxshift.core.rvc.RvcModels;

import org.junit.jupiter.api.Test;

public class RvcTests {

    /** Fake networks that pass audio through losslessly (apart from resampling), with the real tensor shapes. */
    static final class FakeModels implements RvcModels {
        final int rate;
        volatile float[] lastPitchf;
        FakeModels(int rate) { this.rate = rate; }
        public int outSampleRate() { return rate; }
        public boolean hasPitch() { return true; }
        public Embedding embed(float[] a) {
            int f = (a.length - 400) / 320 + 1;
            float[] feats = new float[f * 320];
            for (int i = 0; i < f; i++) System.arraycopy(a, i * 320, feats, i * 320, 320);
            return new Embedding(feats, f, 320);
        }
        public float[] pitch(float[] a) {
            float[] p = new float[a.length / 160 + 1];
            java.util.Arrays.fill(p, 200f);
            return p;
        }
        public float[] synth(float[] feats, int frames, int ch, long[] coarse, float[] pitchf, long sid) {
            lastPitchf = pitchf;
            int hop = rate / 100;
            float[] out = new float[frames * hop];
            for (int t = 0; t < frames; t++) {
                int off = t * 320 + (t % 2) * 160;
                for (int j = 0; j < hop; j++) {
                    double pos = (double) j * 160 / hop;
                    int i0 = (int) pos;
                    double fr = pos - i0;
                    int i1 = Math.min(159, i0 + 1);
                    out[t * hop + j] = (float) (feats[off + i0] * (1 - fr) + feats[off + i1] * fr);
                }
            }
            return out;
        }
        public void close() {}
    }

    static float[] mix(int rate, int n) {
        double[] hz = {150, 230, 310, 470};
        float[] x = new float[n];
        for (int i = 0; i < n; i++) {
            double v = 0;
            for (double h : hz) v += 0.2 * Math.sin(2 * Math.PI * h * i / rate + h);
            x[i] = (float) v;
        }
        return x;
    }

    @Test
    public void coarsePitchMatchesReference() {
        long[] c = RvcMath.coarse(new float[] {0f, 50f, 1100f, 5000f, 100f, 200f, 400f});
        assertEquals(1L, c[0]);
        assertEquals(1L, c[1]);
        assertEquals(255L, c[2]);
        assertEquals(255L, c[3]);
        assertTrue(c[4] < c[5] && c[5] < c[6], "monotonic");
    }

    @Test
    public void shiftAndUpsample() {
        float[] s = RvcMath.shift(new float[] {100f, 0f}, 12);
        assertEquals(200f, s[0], 0.01f);
        assertEquals(0f, s[1], 0f);
        float[] u = RvcMath.upsample2x(new float[] {1, 2, 3, 4}, 2, 2);
        assertEquals(8, u.length);
        assertEquals(3f, u[4], 0f);
        assertEquals(4f, u[7], 0f);
        assertEquals(1f, u[2], 0f);
    }

    static void runDelay(int rate, RvcConfig cfg) throws Exception {
        FakeModels m = new FakeModels(rate);
        RvcEngine e = new RvcEngine(m, false, cfg, 1, false);
        try {
            int B = e.blockSize();
            int D = e.delaySamples();
            int steps = 40;
            float[] in = mix(rate, B * steps);
            float[] out = new float[in.length];
            for (int k = 0; k < steps; k++) {
                float[] blk = java.util.Arrays.copyOfRange(in, k * B, (k + 1) * B);
                float[] o = e.step(blk);
                assertEquals(B, o.length);
                System.arraycopy(o, 0, out, k * B, B);
            }
            double err = 0, ref = 0, maxStep = 0;
            int from = B * 8;
            for (int n = from; n < in.length; n++) {
                double d = out[n] - in[n - D];
                err += d * d;
                ref += (double) in[n - D] * in[n - D];
                maxStep = Math.max(maxStep, Math.abs(out[n] - out[n - 1]));
            }
            assertTrue(err / ref < 0.01, "relative error " + err / ref + " at " + rate);
            assertTrue(maxStep < 0.15, "discontinuity " + maxStep);
            assertEquals(0L, e.shortOutputs());
        } finally {
            e.close();
        }
    }

    @Test
    public void outputIsInputDelayedByAlgorithmicDelay48k() throws Exception {
        runDelay(48000, RvcConfig.BALANCED);
    }

    @Test
    public void outputIsInputDelayedByAlgorithmicDelay40kFast() throws Exception {
        runDelay(40000, RvcConfig.FAST);
    }

    @Test
    public void toneStaysContinuousAcrossBlocks() throws Exception {
        int rate = 32000;
        FakeModels m = new FakeModels(rate);
        RvcEngine e = new RvcEngine(m, false, RvcConfig.QUALITY, 1, false);
        try {
            int B = e.blockSize();
            int steps = 30;
            double maxStep = 0, peak = 0;
            float prev = 0;
            int n0 = 0;
            for (int k = 0; k < steps; k++) {
                float[] blk = new float[B];
                for (int i = 0; i < B; i++) blk[i] = (float) (0.5 * Math.sin(2 * Math.PI * 220.0 * (k * B + i) / rate));
                float[] o = e.step(blk);
                if (k >= 6) {
                    for (float v : o) {
                        maxStep = Math.max(maxStep, Math.abs(v - prev));
                        peak = Math.max(peak, Math.abs(v));
                        prev = v;
                    }
                } else if (o.length > 0) {
                    prev = o[o.length - 1];
                }
            }
            // a 220 Hz, 0.5 amplitude tone changes by at most 2*pi*220/32000*0.5 ~ 0.022 per sample
            assertTrue(maxStep < 0.06, "step " + maxStep);
            assertTrue(peak > 0.4 && peak < 0.6, "peak " + peak);
        } finally {
            e.close();
        }
    }

    @Test
    public void pitchParamReachesTheModel() throws Exception {
        FakeModels m = new FakeModels(48000);
        RvcEngine e = new RvcEngine(m, false, RvcConfig.FAST, 1, false);
        try {
            e.setParam("pitch", -12);
            e.step(new float[e.blockSize()]);
            assertEquals(100f, m.lastPitchf[0], 0.01f);
        } finally {
            e.close();
        }
    }

    @Test
    public void asyncPathProducesBlocksOfTheRightSize() throws Exception {
        FakeModels m = new FakeModels(48000);
        RvcEngine e = new RvcEngine(m, false, RvcConfig.FAST, 2, false);
        try {
            int B = e.blockSize();
            float[] in = new float[B];
            float[] out = new float[B];
            for (int i = 0; i < 10; i++) {
                e.process(in, out);
                Thread.sleep(20);
            }
            assertEquals("ok", e.status().substring(0, 2));
        } finally {
            e.close();
        }
    }
}
