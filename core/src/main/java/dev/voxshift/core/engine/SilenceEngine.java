package dev.voxshift.core.engine;

/** Always returns silence. Useful for testing the pipeline. */
public final class SilenceEngine implements VoiceEngine {
    @Override
    public void setParam(String key, float value) {}

    @Override
    public float[] process(float[] mono, int n) {
        return new float[n];
    }

    @Override
    public void close() {}
}
