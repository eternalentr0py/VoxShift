package dev.voxshift.app.engine;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

import android.util.Half;

import dev.voxshift.core.rvc.Embedding;
import dev.voxshift.core.rvc.RvcModels;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * RVC voice conversion on ONNX Runtime: ContentVec/HuBERT + RMVPE + the voice model.
 * Model contract: see docs/ONDEVICE_MODELS.md. ORT sessions are thread-safe, so one instance can
 * serve several streams.
 */
public final class OrtRvcModels implements RvcModels {

    /** Execution provider to try. Anything that cannot be enabled silently falls back to the CPU. */
    public enum Accel { CPU, XNNPACK, NNAPI }

    private final OrtEnvironment env;
    private final OrtSession hubert;
    private final OrtSession rmvpe;
    private final OrtSession synth;

    private final int outRate;
    private final boolean pitch;
    private final int embChannels;
    private final String hubertIn;
    private final String hubertOut;
    private final String rmvpeWave;
    private final String rmvpeThreshold;
    private final boolean featsHalf;
    private final boolean audioHalf;
    private final boolean hasSidInput;
    private final String info;
    private final List<OrtSession.SessionOptions> options;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private boolean closed;

    private OrtRvcModels(OrtEnvironment env, OrtSession hubert, OrtSession rmvpe, OrtSession synth,
                         List<OrtSession.SessionOptions> options, String note) throws Exception {
        this.options = options;
        this.env = env;
        this.hubert = hubert;
        this.rmvpe = rmvpe;
        this.synth = synth;

        JSONObject meta = readMetadata(synth);
        this.outRate = meta.optInt("samplingRate", 0);
        if (outRate != 32000 && outRate != 40000 && outRate != 48000) {
            throw new Exception("Voice model has no usable metadata (samplingRate). Export it with the \"export to ONNX\" tool of w-okada's voice changer.");
        }
        this.pitch = meta.optBoolean("f0", true);
        int ch = meta.optInt("embChannels", 768);
        int layer = meta.optInt("embOutputLayer", 12);
        boolean proj = meta.optBoolean("useFinalProj", false);
        this.embChannels = ch;

        Set<String> hin = hubert.getInputNames();
        this.hubertIn = hin.iterator().next();
        Set<String> hout = hubert.getOutputNames();
        String want = layer == 9 ? "units9" : (proj ? "unit12s" : "unit12");
        this.hubertOut = hout.contains(want) ? want : hout.iterator().next();

        String wave = null;
        String thr = null;
        for (String n : rmvpe.getInputNames()) {
            if (n.toLowerCase(Locale.ROOT).contains("thresh")) thr = n;
            else if (wave == null) wave = n;
        }
        if (wave == null) throw new Exception("RMVPE model has no audio input");
        this.rmvpeWave = wave;
        this.rmvpeThreshold = thr;

        Map<String, ai.onnxruntime.NodeInfo> sin = synth.getInputInfo();
        if (!sin.containsKey("feats")) throw new Exception("Voice model has no \"feats\" input; it is not an RVC export");
        this.featsHalf = ((TensorInfo) sin.get("feats").getInfo()).type == OnnxJavaType.FLOAT16;
        this.hasSidInput = sin.containsKey("sid");
        String outName = synth.getOutputNames().iterator().next();
        this.audioHalf = ((TensorInfo) synth.getOutputInfo().get(outName).getInfo()).type == OnnxJavaType.FLOAT16;

        this.info = outRate / 1000 + " kHz · " + (pitch ? "pitch" : "no pitch") + " · " + ch + "d · "
                + (featsHalf ? "fp16" : "fp32") + (note.isEmpty() ? "" : " · " + note);
    }

    public static OrtRvcModels load(String synthPath, String hubertPath, String rmvpePath, Accel accel, int threads)
            throws Exception {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        StringBuilder note = new StringBuilder();
        OrtSession h = null;
        OrtSession r = null;
        OrtSession s = null;
        List<OrtSession.SessionOptions> opts = new ArrayList<>();
        try {
            h = open(env, hubertPath, "HuBERT", accel, threads, note, opts);
            r = open(env, rmvpePath, "RMVPE", accel, threads, note, opts);
            s = open(env, synthPath, "voice model", accel, threads, note, opts);
            return new OrtRvcModels(env, h, r, s, opts, note.toString().trim());
        } catch (Throwable e) {
            closeQuietly(h);
            closeQuietly(r);
            closeQuietly(s);
            closeOptions(opts);
            if (e instanceof Exception) throw (Exception) e;
            throw new Exception(e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
        }
    }

    /** Options must outlive their session, so they are collected in {@code keep} and closed with the models. */
    private static OrtSession open(OrtEnvironment env, String path, String what, Accel accel, int threads,
                                   StringBuilder note, List<OrtSession.SessionOptions> keep) throws Exception {
        if (path == null || path.isEmpty() || !new java.io.File(path).isFile()) {
            throw new Exception("Choose the " + what + " file first");
        }
        String low = path.toLowerCase(Locale.ROOT);
        if (low.endsWith(".index")) {
            throw new Exception("The " + what + " file is a .index (FAISS retrieval index). VoxShift does not use those. Choose an .onnx file.");
        }
        if (low.endsWith(".pth") || low.endsWith(".pt") || low.endsWith(".ckpt")) {
            throw new Exception("The " + what + " file is a PyTorch checkpoint. It must be exported to .onnx first.");
        }
        if (accel != Accel.CPU) {
            OrtSession.SessionOptions o = new OrtSession.SessionOptions();
            try {
                // XNNPACK has its own thread pool; ORT's pool is then kept at one thread
                o.setIntraOpNumThreads(accel == Accel.XNNPACK ? 1 : threads);
                if (enable(o, accel, threads)) {
                    OrtSession ses = env.createSession(path, o);
                    keep.add(o);
                    return ses;
                }
                note.append(what).append(": ").append(accel).append(" unavailable, CPU used. ");
            } catch (Throwable t) {
                note.append(what).append(": ").append(accel).append(" failed, CPU used. ");
            }
            try { o.close(); } catch (Throwable ignored) { /* nothing to do */ }
        }
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(threads);
        try {
            OrtSession ses = env.createSession(path, o);
            keep.add(o);
            return ses;
        } catch (Exception e) {
            o.close();
            throw new Exception("Cannot load " + what + ": " + e.getMessage());
        }
    }

    private static void closeOptions(List<OrtSession.SessionOptions> opts) {
        for (OrtSession.SessionOptions o : opts) {
            try { o.close(); } catch (Throwable ignored) { /* nothing to do */ }
        }
    }

    /** Enables a provider through reflection so the app still works if an ORT build lacks it. */
    private static boolean enable(OrtSession.SessionOptions o, Accel accel, int threads) {
        try {
            if (accel == Accel.XNNPACK) {
                Map<String, String> cfg = new HashMap<>();
                cfg.put("intra_op_num_threads", String.valueOf(threads));
                Method m = OrtSession.SessionOptions.class.getMethod("addXnnpack", Map.class);
                m.invoke(o, cfg);
                return true;
            }
            if (accel == Accel.NNAPI) {
                Class<?> flags = Class.forName("ai.onnxruntime.providers.NNAPIFlags");
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object set = EnumSet.of((Enum) Enum.valueOf((Class<Enum>) flags, "CPU_DISABLED"));
                Method m = OrtSession.SessionOptions.class.getMethod("addNnapi", EnumSet.class);
                m.invoke(o, set);
                return true;
            }
        } catch (Throwable t) {
            return false;
        }
        return false;
    }

    private static void closeQuietly(OrtSession s) {
        if (s == null) return;
        try { s.close(); } catch (Throwable ignored) { /* nothing to do */ }
    }

    private static JSONObject readMetadata(OrtSession synth) throws Exception {
        Map<String, String> custom = synth.getMetadata().getCustomMetadata();
        String json = custom == null ? null : custom.get("metadata");
        if (json == null) return new JSONObject();
        return new JSONObject(json);
    }

    public String info() { return info; }

    @Override public int outSampleRate() { return outRate; }

    @Override public boolean hasPitch() { return pitch; }

    @Override
    public Embedding embed(float[] audio) throws Exception {
        lock.readLock().lock();
        try {
            checkOpen();
            return embedLocked(audio);
        } finally {
            lock.readLock().unlock();
        }
    }

    private Embedding embedLocked(float[] audio) throws Exception {
        try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), new long[] {1, audio.length});
             OrtSession.Result r = hubert.run(Collections.singletonMap(hubertIn, in), Collections.singleton(hubertOut))) {
            OnnxTensor t = (OnnxTensor) r.get(0);
            long[] shape = t.getInfo().getShape();
            int frames = (int) shape[shape.length - 2];
            int ch = (int) shape[shape.length - 1];
            if (ch != embChannels) {
                throw new Exception("HuBERT gives " + ch + " channels but the voice model wants " + embChannels);
            }
            float[] f = readFloats(t);
            return new Embedding(f, frames, ch);
        }
    }

    @Override
    public float[] pitch(float[] audio) throws Exception {
        lock.readLock().lock();
        try {
            checkOpen();
            return pitchLocked(audio);
        } finally {
            lock.readLock().unlock();
        }
    }

    private float[] pitchLocked(float[] audio) throws Exception {
        Map<String, OnnxTensor> in = new HashMap<>();
        try {
            in.put(rmvpeWave, OnnxTensor.createTensor(env, FloatBuffer.wrap(audio), new long[] {1, audio.length}));
            if (rmvpeThreshold != null) {
                in.put(rmvpeThreshold, OnnxTensor.createTensor(env, FloatBuffer.wrap(new float[] {0.3f}), new long[] {1}));
            }
            try (OrtSession.Result r = rmvpe.run(in)) {
                return readFloats((OnnxTensor) r.get(0));
            }
        } finally {
            for (OnnxTensor t : in.values()) t.close();
        }
    }

    @Override
    public float[] synth(float[] feats, int frames, int channels, long[] pitchCoarse, float[] pitchf, long sid)
            throws Exception {
        lock.readLock().lock();
        try {
            checkOpen();
            return synthLocked(feats, frames, channels, pitchCoarse, pitchf, sid);
        } finally {
            lock.readLock().unlock();
        }
    }

    private float[] synthLocked(float[] feats, int frames, int channels, long[] pitchCoarse, float[] pitchf, long sid)
            throws Exception {
        Map<String, OnnxTensor> in = new HashMap<>();
        try {
            long[] fshape = {1, frames, channels};
            if (featsHalf) {
                ShortBuffer sb = ShortBuffer.allocate(feats.length);
                for (float v : feats) sb.put(Half.toHalf(v));
                sb.rewind();
                in.put("feats", OnnxTensor.createTensor(env, sb, fshape, OnnxJavaType.FLOAT16));
            } else {
                in.put("feats", OnnxTensor.createTensor(env, FloatBuffer.wrap(feats), fshape));
            }
            in.put("p_len", OnnxTensor.createTensor(env, LongBuffer.wrap(new long[] {frames}), new long[] {1}));
            if (hasSidInput) {
                in.put("sid", OnnxTensor.createTensor(env, LongBuffer.wrap(new long[] {sid}), new long[] {1}));
            }
            if (pitch && pitchCoarse != null && pitchf != null) {
                in.put("pitch", OnnxTensor.createTensor(env, LongBuffer.wrap(pitchCoarse), new long[] {1, frames}));
                in.put("pitchf", OnnxTensor.createTensor(env, FloatBuffer.wrap(pitchf), new long[] {1, frames}));
            }
            String outName = synth.getOutputNames().iterator().next();
            try (OrtSession.Result r = synth.run(in, Collections.singleton(outName))) {
                float[] a = readFloats((OnnxTensor) r.get(0));
                for (int i = 0; i < a.length; i++) {
                    float v = a[i];
                    a[i] = v > 1f ? 1f : (v < -1f ? -1f : v);
                }
                return a;
            }
        } finally {
            for (OnnxTensor t : in.values()) t.close();
        }
    }

    /** Copies a tensor's contents into a float[], converting from fp16 when needed. */
    private static float[] readFloats(OnnxTensor t) {
        TensorInfo ti = t.getInfo();
        if (ti.type == OnnxJavaType.FLOAT16) {
            ByteBuffer bb = t.getByteBuffer().order(ByteOrder.nativeOrder());
            int n = bb.remaining() / 2;
            float[] out = new float[n];
            for (int i = 0; i < n; i++) out[i] = Half.toFloat(bb.getShort(i * 2));
            return out;
        }
        FloatBuffer fb = t.getFloatBuffer();
        float[] out = new float[fb.remaining()];
        fb.get(out);
        return out;
    }

    private void checkOpen() throws Exception {
        if (closed) throw new Exception("Models were unloaded");
    }

    /** Waits for steps in flight, then frees the native sessions. Later calls fail cleanly. */
    @Override
    public void close() {
        lock.writeLock().lock();
        try {
            if (closed) return;
            closed = true;
            closeQuietly(hubert);
            closeQuietly(rmvpe);
            closeQuietly(synth);
            closeOptions(options);
        } finally {
            lock.writeLock().unlock();
        }
    }
}
