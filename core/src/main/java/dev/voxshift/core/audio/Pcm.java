package dev.voxshift.core.audio;

/** int16 little-endian PCM helpers. */
public final class Pcm {
    private Pcm() {}

    /** Downmixes interleaved int16 LE bytes to mono floats in [-1, 1). Returns the number of frames. */
    public static int bytesToMonoFloat(byte[] b, int off, int len, int channels, float[] outMono) {
        int frames = len / (2 * channels);
        int p = off;
        for (int f = 0; f < frames; f++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                sum += (short) ((b[p] & 0xFF) | (b[p + 1] << 8));
                p += 2;
            }
            outMono[f] = sum / (32768f * channels);
        }
        return frames;
    }

    /** Writes mono floats as interleaved int16 LE (the mono signal is copied to every channel). */
    public static void monoFloatToBytes(float[] mono, int frames, int channels, byte[] out, int off) {
        int p = off;
        for (int f = 0; f < frames; f++) {
            float v = mono[f] * 32768f;
            int s = Math.round(v);
            if (s > 32767) s = 32767;
            if (s < -32768) s = -32768;
            byte lo = (byte) s;
            byte hi = (byte) (s >> 8);
            for (int c = 0; c < channels; c++) {
                out[p++] = lo;
                out[p++] = hi;
            }
        }
    }

    public static float[] bytesToFloat(byte[] b, int off, int len) {
        int n = len / 2;
        float[] r = new float[n];
        for (int i = 0; i < n; i++) {
            r[i] = ((short) ((b[off + 2 * i] & 0xFF) | (b[off + 2 * i + 1] << 8))) / 32768f;
        }
        return r;
    }

    public static byte[] floatToBytes(float[] x, int n) {
        byte[] out = new byte[n * 2];
        monoFloatToBytes(x, n, 1, out, 0);
        return out;
    }

    /** RMS level of a float buffer (0..1). */
    public static float rms(float[] x, int n) {
        if (n <= 0) return 0f;
        double s = 0;
        for (int i = 0; i < n; i++) s += (double) x[i] * x[i];
        return (float) Math.sqrt(s / n);
    }
}
