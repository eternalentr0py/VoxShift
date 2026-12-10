package dev.voxshift.core.engine;

/**
 * Converts mono float PCM. Implementations must be safe to call from a single audio thread.
 */
public interface VoiceEngine extends AutoCloseable {
    /** Optional control (e.g. pitch in semitones). Unknown keys are ignored. */
    void setParam(String key, float value);

    /**
     * Process {@code n} samples of mono float audio in [-1, 1).
     * Returns a new array of exactly {@code n} samples (or the same buffer if unmodified).
     */
    float[] process(float[] mono, int n);

    @Override
    void close();
}
