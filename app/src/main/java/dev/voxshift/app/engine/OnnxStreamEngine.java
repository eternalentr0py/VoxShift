package dev.voxshift.app.engine;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import dev.voxshift.core.engine.AsyncEngine;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Runs a streaming waveform-to-waveform ONNX model on the device (see docs/ONDEVICE_MODELS.md for
 * the model contract). VoxShift ships no model: you bring your own and describe it in a small
 * JSON file next to it.
 *
 * Contract (version 1):
 *   input  "audio"  float32 [1, chunk]   mono, at sample_rate
 *   output "audio"  float32 [1, chunk]
 *   optional recurrent state tensors, fed back from output to input on the next call
 *   optional scalar float32 input receiving the pitch parameter in semitones, shape [1]
 */
public final class OnnxStreamEngine extends AsyncEngine {

    private static final class State {
        String in;
        String out;
        long[] shape;
        float[] data;
    }

    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inName;
    private final String outName;
    private final String pitchName;
    private final List<State> states = new ArrayList<>();
    private volatile float pitch;

    private OnnxStreamEngine(OrtEnvironment env, OrtSession session, JSONObject cfg,
                             int rate, int chunk, int prefill, boolean failOpen, float pitch)
            throws Exception {
        super("On-device AI", rate, chunk, prefill, failOpen);
        this.env = env;
        this.session = session;
        this.inName = cfg.optString("input", "audio");
        this.outName = cfg.optString("output", "audio");
        this.pitchName = cfg.has("pitch_input") ? cfg.getString("pitch_input") : null;
        this.pitch = pitch;
        JSONArray arr = cfg.optJSONArray("states");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                State s = new State();
                s.in = o.getString("in");
                s.out = o.getString("out");
                JSONArray sh = o.getJSONArray("shape");
                s.shape = new long[sh.length()];
                long count = 1;
                for (int k = 0; k < sh.length(); k++) {
                    s.shape[k] = sh.getLong(k);
                    count *= s.shape[k];
                }
                s.data = new float[(int) count];
                states.add(s);
            }
        }
        startWorker();
    }

    /** @throws Exception with a message suitable for showing to the user. */
    public static OnnxStreamEngine create(String modelPath, String configPath, int bufferMs,
                                          boolean failOpen, float pitch) throws Exception {
        if (modelPath == null || modelPath.isEmpty()) throw new Exception("Choose a model file first");
        File mf = new File(modelPath);
        if (!mf.isFile()) throw new Exception("Model file not found");
        if (configPath == null || configPath.isEmpty()) throw new Exception("Choose the model's JSON config");
        JSONObject cfg = new JSONObject(readText(new File(configPath)));
        int rate = cfg.optInt("sample_rate", 16000);
        int chunk = cfg.optInt("chunk", 640);
        if (rate < 8000 || chunk < 64) throw new Exception("Bad sample_rate/chunk in config");
        int chunkMs = Math.max(1, (int) (1000L * chunk / rate));
        int prefill = Math.max(0, (int) Math.ceil(bufferMs / (double) chunkMs) - 1);

        OrtEnvironment env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        opts.setIntraOpNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
        OrtSession session = env.createSession(modelPath, opts);
        try {
            return new OnnxStreamEngine(env, session, cfg, rate, chunk, prefill, failOpen, pitch);
        } catch (Exception e) {
            session.close();
            throw e;
        }
    }

    private static String readText(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int off = 0;
            while (off < b.length) {
                int r = in.read(b, off, b.length - off);
                if (r < 0) break;
                off += r;
            }
            return new String(b, 0, off, "UTF-8");
        }
    }

    private static FloatBuffer direct(float[] a) {
        ByteBuffer bb = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder());
        FloatBuffer fb = bb.asFloatBuffer();
        fb.put(a);
        fb.rewind();
        return fb;
    }

    @Override
    public void setParam(String key, double value) {
        if ("pitch".equals(key)) pitch = (float) value;
    }

    @Override
    protected float[] convert(float[] block) throws Exception {
        List<OnnxTensor> toClose = new ArrayList<>();
        try {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            OnnxTensor audio = OnnxTensor.createTensor(env, direct(block), new long[]{1, block.length});
            toClose.add(audio);
            inputs.put(inName, audio);
            for (State s : states) {
                OnnxTensor t = OnnxTensor.createTensor(env, direct(s.data), s.shape);
                toClose.add(t);
                inputs.put(s.in, t);
            }
            if (pitchName != null) {
                OnnxTensor t = OnnxTensor.createTensor(env, direct(new float[]{pitch}), new long[]{1});
                toClose.add(t);
                inputs.put(pitchName, t);
            }
            try (OrtSession.Result res = session.run(inputs)) {
                float[] out = readFloats(res, outName);
                for (State s : states) {
                    float[] ns = readFloats(res, s.out);
                    if (ns.length != s.data.length) throw new Exception("state '" + s.out + "' has the wrong size");
                    s.data = ns;
                }
                if (out.length != block.length) {
                    float[] fixed = new float[block.length];
                    System.arraycopy(out, Math.max(0, out.length - block.length), fixed,
                            Math.max(0, block.length - out.length), Math.min(out.length, block.length));
                    return fixed;
                }
                return out;
            }
        } finally {
            for (OnnxTensor t : toClose) t.close();
        }
    }

    private static float[] readFloats(OrtSession.Result res, String name) throws Exception {
        Optional<OnnxValue> v = res.get(name);
        if (!v.isPresent()) throw new Exception("model has no output '" + name + "'");
        FloatBuffer fb = ((OnnxTensor) v.get()).getFloatBuffer();
        float[] a = new float[fb.remaining()];
        fb.get(a);
        return a;
    }

    @Override
    protected void onWorkerClosed() {
        try {
            session.close();
        } catch (OrtException ignored) {
        }
    }
}
