package dev.voxshift.core.pipeline;

import dev.voxshift.core.audio.FloatFifo;
import dev.voxshift.core.audio.Pcm;
import dev.voxshift.core.audio.Resampler;
import dev.voxshift.core.engine.VoiceEngine;

/**
 * Adapts a client's PCM stream (any rate, 1..8 channels, arbitrary chunk sizes) to a
 * {@link VoiceEngine} and back. Every call returns exactly as many bytes as it was given, which
 * is what an AudioRecord.read() hook needs.
 *
 * Not thread-safe: one pipeline per client connection, driven from one thread.
 */
public final class StreamPipeline {
    private final VoiceEngine engine;
    private final int clientRate;
    private final int channels;
    private final Resampler down;
    private final Resampler up;
    private final FloatFifo engineIn = new FloatFifo(4096);
    private final FloatFifo clientOut = new FloatFifo(8192);
    private final float[] blockIn;
    private final float[] blockOut;
    private float[] monoScratch = new float[0];
    private volatile boolean bypass;

    private volatile float inLevel;
    private volatile float outLevel;
    private volatile long underruns;
    private volatile long frames;

    public StreamPipeline(VoiceEngine engine, int clientRate, int channels) {
        this.engine = engine;
        this.clientRate = clientRate;
        this.channels = channels;
        this.down = new Resampler(clientRate, engine.sampleRate());
        this.up = new Resampler(engine.sampleRate(), clientRate);
        this.blockIn = new float[engine.blockSize()];
        this.blockOut = new float[engine.blockSize()];
        // Prime the output so steady-state pops never run dry: one engine block plus resampler delay.
        long primeSamples = (long) engine.blockSize() * clientRate / engine.sampleRate()
                + down.delayInputSamples() + up.delayInputSamples() * (long) clientRate / engine.sampleRate() + 64;
        clientOut.pushZeros((int) primeSamples);
    }

    public VoiceEngine engine() {
        return engine;
    }

    public void setBypass(boolean bypass) {
        this.bypass = bypass;
    }

    /** Level of the last chunk of microphone input, 0..1 (RMS). */
    public float inputLevel() { return inLevel; }

    /** Level of the last chunk sent back to the app, 0..1 (RMS). */
    public float outputLevel() { return outLevel; }

    /** Number of times the output ran dry after start-up (audible as a gap). */
    public long underruns() { return underruns; }

    public long frames() { return frames; }

    /** Estimated delay added by this pipeline plus the engine, in milliseconds. */
    public int latencyMs() {
        double engineMs = 1000.0 * (engine.latencySamples() + engine.blockSize()) / engine.sampleRate();
        double resampleMs = 1000.0 * (down.delayInputSamples() / (double) clientRate)
                + 1000.0 * (up.delayInputSamples() / (double) engine.sampleRate());
        return (int) Math.round(engineMs + resampleMs);
    }

    /**
     * Converts {@code len} bytes of interleaved int16 LE PCM in place of the same length.
     * @return a new array with exactly {@code len} bytes (a multiple of the frame size)
     */
    public byte[] process(byte[] pcm, int off, int len) {
        int frameBytes = 2 * channels;
        int n = len / frameBytes;
        byte[] result = new byte[len];
        if (n == 0) {
            System.arraycopy(pcm, off, result, 0, len);
            return result;
        }
        if (monoScratch.length < n) monoScratch = new float[n];
        Pcm.bytesToMonoFloat(pcm, off, n * frameBytes, channels, monoScratch);
        inLevel = Pcm.rms(monoScratch, n);
        frames += n;

        if (bypass) {
            System.arraycopy(pcm, off, result, 0, len);
            outLevel = inLevel;
            return result;
        }

        float[] ds = down.process(monoScratch, 0, n);
        engineIn.push(ds, 0, ds.length);
        int bs = blockIn.length;
        while (engineIn.size() >= bs) {
            engineIn.pop(blockIn, 0, bs);
            engine.process(blockIn, blockOut);
            float[] us = up.process(blockOut, 0, bs);
            clientOut.push(us, 0, us.length);
        }

        float[] mono = new float[n];
        int got = clientOut.pop(mono, 0, n);
        if (got < n) underruns++; // the rest stays zero
        outLevel = Pcm.rms(mono, n);
        Pcm.monoFloatToBytes(mono, n, channels, result, 0);
        int tail = len - n * frameBytes;
        if (tail > 0) System.arraycopy(pcm, off + n * frameBytes, result, n * frameBytes, tail);
        return result;
    }

    public void setParam(String key, double value) {
        engine.setParam(key, value);
    }

    public void close() {
        engine.close();
    }
}
