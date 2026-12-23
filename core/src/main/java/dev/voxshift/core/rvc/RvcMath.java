package dev.voxshift.core.rvc;

/** Numeric helpers that must match the RVC reference implementation exactly. */
public final class RvcMath {
    private RvcMath() {}

    private static final double F0_MIN = 50.0;
    private static final double F0_MAX = 1100.0;
    private static final double MEL_MIN = 1127.0 * Math.log(1.0 + F0_MIN / 700.0);
    private static final double MEL_MAX = 1127.0 * Math.log(1.0 + F0_MAX / 700.0);

    /** f0 in Hz -> coarse pitch index 1..255 (1 = unvoiced), as in RVC's f0_coarse. */
    public static long[] coarse(float[] f0) {
        long[] out = new long[f0.length];
        double span = MEL_MAX - MEL_MIN;
        for (int i = 0; i < f0.length; i++) {
            double v = 1.0;
            if (f0[i] > 0f) {
                double mel = 1127.0 * Math.log(1.0 + f0[i] / 700.0);
                if (mel > 0) v = (mel - MEL_MIN) * 254.0 / span + 1.0;
            }
            if (v < 1.0) v = 1.0;
            if (v > 255.0) v = 255.0;
            out[i] = Math.round(v);
        }
        return out;
    }

    public static float[] shift(float[] f0, double semitones) {
        if (semitones == 0.0) return f0.clone();
        float factor = (float) Math.pow(2.0, semitones / 12.0);
        float[] out = new float[f0.length];
        for (int i = 0; i < f0.length; i++) out[i] = f0[i] * factor;
        return out;
    }

    /** 50 -> 100 frames per second by repeating every frame (PyTorch interpolate, mode nearest). */
    public static float[] upsample2x(float[] feats, int frames, int channels) {
        float[] out = new float[frames * 2 * channels];
        for (int t = 0; t < frames; t++) {
            System.arraycopy(feats, t * channels, out, t * 2 * channels, channels);
            System.arraycopy(feats, t * channels, out, (t * 2 + 1) * channels, channels);
        }
        return out;
    }
}
