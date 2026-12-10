package dev.voxshift.core.engine;

/**
 * A voice conversion engine working on mono float audio in fixed-size blocks.
 *
 * Implementations must never block the caller for long: engines that need slow inference
 * (neural models, network round trips) extend {@link AsyncEngine}, which moves the work to a
 * worker thread and plays out the results with a fixed delay.
 */
public interface VoiceEngine {
    String name();

    /** Sample rate (Hz) the engine works at. */
    int sampleRate();

    /** Samples per call to {@link #process}, at {@link #sampleRate()}. */
    int blockSize();

    /** Delay between input and output introduced by the engine, in samples at {@link #sampleRate()}. */
    int latencySamples();

    /** in and out both have length {@link #blockSize()}. */
    void process(float[] in, float[] out);

    /** Live parameters, e.g. "pitch" (semitones). Unknown keys are ignored. */
    void setParam(String key, double value);

    /** Short human readable status for the UI ("ok", "reconnecting...", error text). */
    default String status() {
        return "ok";
    }

    /** Blocks the engine had to replace with silence because the converter was too slow. */
    default long underruns() {
        return 0;
    }

    void close();
}
