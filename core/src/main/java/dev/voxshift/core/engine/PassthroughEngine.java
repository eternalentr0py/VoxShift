package dev.voxshift.core.engine;

/** Engine that returns the input unchanged. */
public final class PassthroughEngine implements VoiceEngine {
    @Override
    public void setParam(String key, float value) {}

    @Override
    public float[] process(float[] mono, int n) {
        return mono;
    }

    @Override
    public void close() {}
}
