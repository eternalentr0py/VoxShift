package dev.voxshift.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voxshift.core.audio.Pcm;
import dev.voxshift.core.audio.Resampler;
import dev.voxshift.core.engine.AsyncEngine;
import dev.voxshift.core.engine.GranularPitchEngine;
import dev.voxshift.core.engine.PassthroughEngine;
import dev.voxshift.core.pipeline.StreamPipeline;
import dev.voxshift.core.wire.Wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import org.junit.jupiter.api.Test;

public class CoreTests {

    // ---------- helpers ----------

    static float[] sine(double hz, int rate, int n, double amp) {
        float[] x = new float[n];
        for (int i = 0; i < n; i++) x[i] = (float) (amp * Math.sin(2 * Math.PI * hz * i / rate));
        return x;
    }

    /** Frequency estimate from positive-going zero crossings. */
    static double freq(float[] x, int from, int to, int rate) {
        int crossings = 0;
        int first = -1;
        int last = -1;
        for (int i = Math.max(1, from); i < to; i++) {
            if (x[i - 1] < 0 && x[i] >= 0) {
                double frac = -x[i - 1] / (double) (x[i] - x[i - 1]);
                int pos = i;
                if (first < 0) first = pos;
                last = pos;
                crossings++;
            }
        }
        return (crossings - 1) * (double) rate / (last - first);
    }

    // ---------- wire ----------

    @Test
    public void wireRoundTrip() throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bo);
        Wire.writeHello(out, new Wire.Hello("com.example.chat", 48000, 2));
        Wire.writeReply(out, Wire.STATUS_OK);
        byte[] pcm = {1, 2, 3, 4, 5, 6, 7, 8};
        Wire.writeFrame(out, Wire.TYPE_AUDIO, 7, pcm, 0, pcm.length);
        Wire.writeFrame(out, Wire.TYPE_CONTROL, 8, new byte[0], 0, 0);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bo.toByteArray()));
        Wire.Hello h = Wire.readHello(in);
        assertEquals("com.example.chat", h.pkg);
        assertEquals(48000, h.sampleRate);
        assertEquals(2, h.channels);
        assertEquals(Wire.STATUS_OK, Wire.readReply(in));
        Wire.Frame f = Wire.readFrame(in);
        assertEquals(Wire.TYPE_AUDIO, f.type);
        assertEquals(7, f.seq);
        assertArrayEquals(pcm, f.payload);
        Wire.Frame g = Wire.readFrame(in);
        assertEquals(Wire.TYPE_CONTROL, g.type);
        assertEquals(0, g.payload.length);
    }

    @Test
    public void wireRejectsGarbage() {
        DataInputStream bad = new DataInputStream(new ByteArrayInputStream(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10}));
        assertThrows(IOException.class, () -> Wire.readHello(bad));

        // oversized frame length
        byte[] hdr = {1, 0, 0, 0, 1, 0x7f, (byte) 0xff, (byte) 0xff, (byte) 0xff};
        DataInputStream huge = new DataInputStream(new ByteArrayInputStream(hdr));
        assertThrows(IOException.class, () -> Wire.readFrame(huge));
    }

    // ---------- pcm ----------

    @Test
    public void pcmRoundTripStereo() {
        byte[] b = new byte[8 * 4];
        for (int f = 0; f < 8; f++) {
            short v = (short) (f * 3000 - 9000);
            for (int c = 0; c < 2; c++) {
                b[f * 4 + c * 2] = (byte) v;
                b[f * 4 + c * 2 + 1] = (byte) (v >> 8);
            }
        }
        float[] mono = new float[8];
        assertEquals(8, Pcm.bytesToMonoFloat(b, 0, b.length, 2, mono));
        byte[] back = new byte[b.length];
        Pcm.monoFloatToBytes(mono, 8, 2, back, 0);
        assertArrayEquals(b, back);
    }

    // ---------- resampler ----------

    @Test
    public void resamplerRoundTripKeepsASine() {
        int n = 48000;
        float[] x = sine(440, 48000, n, 0.5);
        Resampler down = new Resampler(48000, 16000);
        Resampler up = new Resampler(16000, 48000);
        float[] d = down.process(x, 0, n);
        assertTrue(Math.abs(d.length - 16000) <= 12, "downsampled length " + d.length);
        float[] y = up.process(d, 0, d.length);
        assertTrue(Math.abs(y.length - 48000) <= 120, "upsampled length " + y.length);
        // total delay is small and constant; find it by correlation, then compare the middle second
        int bestLag = 0;
        double best = -1;
        for (int lag = 0; lag < 200; lag++) {
            double c = 0;
            for (int i = 5000; i < 9000; i++) c += x[i] * y[i + lag];
            if (c > best) { best = c; bestLag = lag; }
        }
        double err = 0, ref = 0;
        for (int i = 8000; i < 40000; i++) {
            double e = x[i] - y[i + bestLag];
            err += e * e;
            ref += (double) x[i] * x[i];
        }
        double snrDb = 10 * Math.log10(ref / err);
        assertTrue(snrDb > 35, "SNR " + snrDb + " dB (lag " + bestLag + ")");
    }

    @Test
    public void resamplerIsChunkInvariant() {
        float[] x = sine(300, 44100, 20000, 0.4);
        Resampler a = new Resampler(44100, 16000);
        float[] whole = a.process(x, 0, x.length);
        Resampler b = new Resampler(44100, 16000);
        int[] chunks = {1, 7, 160, 441, 3, 1000, 17};
        java.util.ArrayList<Float> got = new java.util.ArrayList<>();
        int p = 0, k = 0;
        while (p < x.length) {
            int c = Math.min(chunks[k++ % chunks.length], x.length - p);
            for (float v : b.process(x, p, c)) got.add(v);
            p += c;
        }
        assertEquals(whole.length, got.size());
        for (int i = 0; i < whole.length; i++) assertEquals(whole[i], got.get(i), 1e-6);
    }

    // ---------- granular engine ----------

    @Test
    public void granularEngineShiftsPitch() {
        int rate = 16000;
        int block = 320;
        float[] x = sine(200, rate, rate * 2, 0.5);
        for (double semis : new double[]{-5, 0, 7}) {
            GranularPitchEngine e = new GranularPitchEngine(rate, block, semis);
            float[] y = new float[x.length];
            float[] bi = new float[block];
            float[] bo = new float[block];
            for (int p = 0; p + block <= x.length; p += block) {
                System.arraycopy(x, p, bi, 0, block);
                e.process(bi, bo);
                System.arraycopy(bo, 0, y, p, block);
            }
            double want = 200 * Math.pow(2, semis / 12);
            double got = freq(y, rate / 2, rate * 2 - 400, rate);
            assertEquals(want, got, want * 0.02, "semitones " + semis + " got " + got);
        }
    }

    // ---------- pipeline ----------

    @Test
    public void pipelineAlwaysReturnsSameLength() {
        StreamPipeline p = new StreamPipeline(new PassthroughEngine(16000, 320), 48000, 2);
        int[] sizes = {4, 1920, 400, 7 * 4, 96000 / 4, 1024, 12};
        for (int round = 0; round < 40; round++) {
            for (int s : sizes) {
                byte[] in = new byte[s];
                byte[] out = p.process(in, 0, s);
                assertEquals(s, out.length);
            }
        }
    }

    @Test
    public void pipelinePassthroughKeepsTheSignal() {
        int rate = 48000;
        StreamPipeline p = new StreamPipeline(new PassthroughEngine(16000, 320), rate, 1);
        float[] x = sine(500, rate, rate * 2, 0.4);
        byte[] in = Pcm.floatToBytes(x, x.length);
        byte[] out = new byte[in.length];
        int chunk = 960 * 2; // 20 ms
        for (int o = 0; o + chunk <= in.length; o += chunk) {
            byte[] r = p.process(in, o, chunk);
            System.arraycopy(r, 0, out, o, chunk);
        }
        float[] y = Pcm.bytesToFloat(out, 0, out.length);
        double f = freq(y, rate / 2, rate * 2 - 2000, rate);
        assertEquals(500.0, f, 5.0);
        assertEquals(0, p.underruns(), "no underruns in steady state");
        assertTrue(Pcm.rms(y, y.length) > 0.2f);
        assertTrue(p.latencyMs() < 100, "latency " + p.latencyMs());
    }

    @Test
    public void pipelineBypassIsExact() {
        StreamPipeline p = new StreamPipeline(new GranularPitchEngine(16000, 320, -5), 16000, 1);
        p.setBypass(true);
        byte[] in = new byte[640];
        for (int i = 0; i < in.length; i++) in[i] = (byte) (i * 7);
        assertArrayEquals(in, p.process(in, 0, in.length));
    }

    // ---------- async engine ----------

    static final class HalfGain extends AsyncEngine {
        final long delayMs;
        HalfGain(int block, int prefill, long delayMs) {
            super("test", 16000, block, prefill, false);
            this.delayMs = delayMs;
            startWorker();
        }
        @Override public void setParam(String k, double v) {}
        @Override protected float[] convert(float[] b) throws Exception {
            if (delayMs > 0) Thread.sleep(delayMs);
            float[] o = new float[b.length];
            for (int i = 0; i < b.length; i++) o[i] = b[i] * 0.5f;
            return o;
        }
    }

    @Test
    public void asyncEngineDelaysByPrefillAndConverts() throws Exception {
        int block = 160;
        HalfGain e = new HalfGain(block, 3, 2);
        float[] in = new float[block];
        float[] out = new float[block];
        java.util.Arrays.fill(in, 0.8f);
        double[] levels = new double[12];
        for (int i = 0; i < levels.length; i++) {
            e.process(in, out);
            levels[i] = out[block / 2];
            Thread.sleep(10); // real time pacing: 160 samples @16k = 10 ms
        }
        // the first 3 blocks are the silent prefill, afterwards 0.4 (= 0.8 * 0.5)
        for (int i = 0; i < 3; i++) assertEquals(0.0, levels[i], 1e-6);
        for (int i = 4; i < levels.length; i++) assertEquals(0.4, levels[i], 1e-5, "block " + i);
        assertEquals(0, e.underruns());
        e.close();
    }

    @Test
    public void asyncEngineCountsUnderrunsWhenTooSlow() throws Exception {
        int block = 160;
        HalfGain e = new HalfGain(block, 0, 60); // converter is 6x slower than real time
        float[] in = new float[block];
        float[] out = new float[block];
        for (int i = 0; i < 20; i++) {
            e.process(in, out);
            Thread.sleep(10);
        }
        assertTrue(e.underruns() > 5, "underruns " + e.underruns());
        e.close();
    }
}
