package dev.voxshift.hook;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.util.Log;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed entry point. Loaded into every app that is ticked in this module's LSPosed scope.
 *
 * Hooks android.media.AudioRecord.read(...) (all overloads) and, after the real read has filled
 * the caller's buffer, replaces the contents with audio converted by the VoxShift app.
 *
 * Limits: only apps that capture through the Java AudioRecord class are affected. Apps that
 * capture with native AAudio / OpenSL ES (many games, some call apps) and MediaRecorder-based
 * recording are not.
 *
 * Nothing is written to disk by this class; it exists only inside the target process.
 */
public class MicHook implements IXposedHookLoadPackage {
    static final String TAG = "VoxShiftHook";
    private static final String SELF = "dev.voxshift.app";

    private static final ThreadLocal<Integer> DEPTH = new ThreadLocal<Integer>() {
        @Override
        protected Integer initialValue() {
            return 0;
        }
    };

    private final Map<AudioRecord, BridgeClient> clients =
            Collections.synchronizedMap(new WeakHashMap<AudioRecord, BridgeClient>());

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        final String pkg = lpparam.packageName;
        if (pkg == null || "android".equals(pkg)) return;

        if (SELF.equals(pkg)) {
            hookSelfStatus(lpparam);
            return;
        }

        try {
            XposedBridge.hookAllMethods(AudioRecord.class, "read", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    // The short overloads delegate to the long ones; only the outermost call
                    // may touch the buffer, otherwise it would be converted twice.
                    DEPTH.set(DEPTH.get() + 1);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    int depth = DEPTH.get() - 1;
                    DEPTH.set(depth);
                    if (depth != 0) return;
                    try {
                        onRead(pkg, param);
                    } catch (Throwable t) {
                        Log.w(TAG, "read hook failed in " + pkg + ": " + t);
                    }
                }
            });
            XposedBridge.hookAllMethods(AudioRecord.class, "release", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    BridgeClient c = clients.remove((AudioRecord) param.thisObject);
                    if (c != null) c.release();
                }
            });
            Log.i(TAG, "hooked AudioRecord in " + pkg);
        } catch (Throwable t) {
            Log.w(TAG, "could not hook AudioRecord in " + pkg + ": " + t);
            XposedBridge.log(t);
        }
    }

    private void hookSelfStatus(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> c = Class.forName("dev.voxshift.app.ModuleStatus", false, lpparam.classLoader);
            XposedBridge.hookAllMethods(c, "isActive", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    param.setResult(Boolean.TRUE);
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private void onRead(String pkg, XC_MethodHook.MethodHookParam param) {
        Object r = param.getResult();
        if (!(r instanceof Integer)) return;
        int n = (Integer) r;
        if (n <= 0) return;
        Object[] args = param.args;
        if (args == null || args.length == 0) return;

        AudioRecord rec = (AudioRecord) param.thisObject;
        int encoding = rec.getAudioFormat();
        int channels = Math.max(1, rec.getChannelCount());
        int rate = rec.getSampleRate();

        BridgeClient c;
        synchronized (clients) {
            c = clients.get(rec);
            if (c == null) {
                c = new BridgeClient(pkg, rate, channels);
                clients.put(rec, c);
            }
        }

        Object buf = args[0];
        if (buf instanceof short[] && encoding == AudioFormat.ENCODING_PCM_16BIT) {
            short[] s = (short[]) buf;
            int off = (Integer) args[1];
            byte[] tmp = new byte[n * 2];
            for (int i = 0; i < n; i++) {
                tmp[2 * i] = (byte) s[off + i];
                tmp[2 * i + 1] = (byte) (s[off + i] >> 8);
            }
            if (c.process(tmp, tmp.length) != BridgeClient.PASS) {
                for (int i = 0; i < n; i++) {
                    s[off + i] = (short) ((tmp[2 * i] & 0xFF) | (tmp[2 * i + 1] << 8));
                }
            }
        } else if (buf instanceof float[] && encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            float[] f = (float[]) buf;
            int off = (Integer) args[1];
            byte[] tmp = new byte[n * 2];
            for (int i = 0; i < n; i++) {
                int v = Math.round(f[off + i] * 32768f);
                if (v > 32767) v = 32767;
                if (v < -32768) v = -32768;
                tmp[2 * i] = (byte) v;
                tmp[2 * i + 1] = (byte) (v >> 8);
            }
            if (c.process(tmp, tmp.length) != BridgeClient.PASS) {
                for (int i = 0; i < n; i++) {
                    f[off + i] = ((short) ((tmp[2 * i] & 0xFF) | (tmp[2 * i + 1] << 8))) / 32768f;
                }
            }
        } else if (buf instanceof byte[] && encoding == AudioFormat.ENCODING_PCM_16BIT) {
            byte[] b = (byte[]) buf;
            int off = (Integer) args[1];
            byte[] tmp = new byte[n];
            System.arraycopy(b, off, tmp, 0, n);
            if (c.process(tmp, n) != BridgeClient.PASS) System.arraycopy(tmp, 0, b, off, n);
        } else if (buf instanceof ByteBuffer && encoding == AudioFormat.ENCODING_PCM_16BIT) {
            // AudioRecord writes into [0, n) of the buffer, independent of its position.
            ByteBuffer bb = ((ByteBuffer) buf).duplicate();
            bb.clear();
            if (bb.capacity() < n) return;
            byte[] tmp = new byte[n];
            bb.get(tmp, 0, n);
            if (c.process(tmp, n) != BridgeClient.PASS) {
                bb.clear();
                bb.put(tmp, 0, n);
            }
        }
        // 8-bit and float-in-bytes captures are left untouched.
    }
}
