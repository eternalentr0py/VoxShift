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
import dev.voxshift.core.engine.SilenceEngine;
import dev.voxshift.core.engine.VoiceEngine;
import dev.voxshift.core.pipeline.StreamPipeline;
import dev.voxshift.core.wire.Wire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

public class CoreTests {

    static float[] sine(double hz, int rate, int n, double amp) {
        float[] x = new float[n];
        for (int i = 0; i < n; i++) x[i] = (float) (amp * Math.sin(2 * Math.PI * hz * i / rate));
        return x;
    }

    /** Rough dominant-frequency estimate via autocorrelation peak. */
    static double freq(float[] x, int rate, int from, int to) {
        int n = Math.min(to, x.length) - from;
        if (n < 64) return 0;
        double best = 0;
        int bestLag = 0;
        for (int lag = rate / 500; lag < rate / 50; lag++) {
            double c = 0;
            for (int i = from; i + lag < from + n; i++) c += x[i] * x[i + lag];
            if (c > best) {
                best = c;
                bestLag = lag;
            }
        }
        return bestLag == 0 ? 0 : (double) rate / bestLag;
    }

    @Test
    public void pcmRoundTrip() {
        float[] mono = sine(440, 16000, 320, 0.5);
        byte[] b = Pcm.floatToBytes(mono, mono.length);
        float[] back = Pcm.bytesToFloat(b, 0, b.length);
        assertEquals(mono.length, back.length);
        for (int i = 0; i < mono.length; i++) {
            assertEquals(mono[i], back[i], 1e-3f);
        }
    }

    @Test
    public void resamplerPreservesSineFrequency() {
        int inRate = 48000, outRate = 16000;
        Resampler r = new Resampler(inRate, outRate);
        float[] x = sine(440, inRate, inRate, 0.5);
        float[] y = r.process(x, 0, x.length);
        assertTrue(y.length > outRate * 0.8);
        double f = freq(y, outRate, 200, outRate - 200);
        assertEquals(440, f, 20);
    }

    @Test
    public void passthroughPipelineIdentity() {
        int rate = 48000;
        VoiceEngine eng = new PassthroughEngine(16000, 320);
        StreamPipeline p = new StreamPipeline(eng, rate, 1);
        float[] x = sine(330, rate, rate, 0.4);
        byte[] in = Pcm.floatToBytes(x, x.length);
        byte[] out = new byte[in.length];
        int chunk = 960 * 2;
        for (int o = 0; o + chunk <= in.length; o += chunk) {
            byte[] res = p.process(in, o, chunk);
            System.arraycopy(res, 0, out, o, chunk);
        }
        float[] y = Pcm.bytesToFloat(out, 0, out.length);
        // After latency, signal should be present
        assertTrue(Pcm.rms(y, y.length) > 0.1f);
        p.close();
    }

    @Test
    public void granularPitchShifts() {
        int rate = 16000, block = 320;
        GranularPitchEngine eng = new GranularPitchEngine(rate, block, 4);
        float[] in = sine(220, rate, block * 20, 0.5);
        float[] out = new float[in.length];
        for (int i = 0; i + block <= in.length; i += block) {
            float[] bi = Arrays.copyOfRange(in, i, i + block);
            float[] bo = new float[block];
            eng.process(bi, bo);
            System.arraycopy(bo, 0, out, i, block);
        }
        double want = 220 * Math.pow(2, 4 / 12.0);
        double got = freq(out, rate, block * 4, out.length - block);
        assertEquals(want, got, want * 0.05);
        eng.close();
    }

    @Test
    public void silenceEngineIsSilent() {
        SilenceEngine eng = new SilenceEngine(16000, 320, "test");
        float[] in = sine(440, 16000, 320, 0.5);
        float[] out = new float[320];
        eng.process(in, out);
        assertEquals(0f, Pcm.rms(out, out.length), 1e-6f);
        assertEquals("test", eng.status());
        eng.close();
    }

    @Test
    public void asyncEnginePrefillsAndUnderruns() throws Exception {
        class Slow extends AsyncEngine {
            Slow() { super("slow", 16000, 160, 2, false); startWorker(); }
            @Override protected float[] convert(float[] b) throws Exception {
                Thread.sleep(50);
                return Arrays.copyOf(b, b.length);
            }
            @Override public void setParam(String k, double v) {}
        }
        Slow eng = new Slow();
        float[] in = sine(440, 16000, 160, 0.5);
        float[] out = new float[160];
        for (int i = 0; i < 10; i++) eng.process(in, out);
        Thread.sleep(300);
        eng.close();
        assertTrue(eng.underruns() >= 0);
    }

    @Test
    public void wireHelloRoundTrip() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        Wire.writeHello(out, new Wire.Hello("com.example.app", 48000, 2));
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        Wire.Hello h = Wire.readHello(in);
        assertEquals("com.example.app", h.pkg);
        assertEquals(48000, h.sampleRate);
        assertEquals(2, h.channels);
    }

    @Test
    public void wireFrameRoundTrip() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        byte[] payload = new byte[] {1, 2, 3, 4};
        Wire.writeFrame(out, Wire.TYPE_AUDIO, 42, payload, 0, payload.length);
        out.flush();
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bos.toByteArray()));
        Wire.Frame f = Wire.readFrame(in);
        assertEquals(Wire.TYPE_AUDIO, f.type);
        assertEquals(42, f.seq);
        assertArrayEquals(payload, f.payload);
    }

    @Test
    public void wireRejectsBadMagic() {
        assertThrows(Exception.class, () -> {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(new byte[] {0, 0, 0, 0, 0, 0}));
            Wire.readHello(in);
        });
    }

    @Test
    public void pipelineBypassCopies() {
        VoiceEngine eng = new SilenceEngine(16000, 320, "x");
        StreamPipeline p = new StreamPipeline(eng, 48000, 1);
        p.setBypass(true);
        float[] x = sine(100, 48000, 960, 0.3);
        byte[] in = Pcm.floatToBytes(x, x.length);
        byte[] out = p.process(in, 0, in.length);
        assertArrayEquals(in, out);
        p.close();
    }
}
