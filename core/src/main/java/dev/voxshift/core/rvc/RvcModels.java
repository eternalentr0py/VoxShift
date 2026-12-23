package dev.voxshift.core.rvc;

/**
 * The three neural networks of an RVC voice conversion, behind a small interface so the streaming
 * logic can be tested without ONNX Runtime. Implementations must be thread-safe: several client
 * streams may share one instance.
 */
public interface RvcModels {
    /** Output sample rate of the voice model (32000, 40000 or 48000). */
    int outSampleRate();

    /** True for models trained with pitch (f0) conditioning. */
    boolean hasPitch();

    /** HuBERT / ContentVec: 16 kHz mono audio -> features at 50 frames per second. */
    Embedding embed(float[] audio16k) throws Exception;

    /** RMVPE: 16 kHz mono audio -> f0 in Hz at 100 frames per second (0 = unvoiced). */
    float[] pitch(float[] audio16k) throws Exception;

    /**
     * Voice model. feats are already upsampled to 100 frames per second. pitchCoarse / pitchf are
     * null for models without pitch. Returns audio at {@link #outSampleRate()}, normally
     * frames * outSampleRate / 100 samples.
     */
    float[] synth(float[] feats, int frames, int channels, long[] pitchCoarse, float[] pitchf, long speakerId)
            throws Exception;

    void close();
}
