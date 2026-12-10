package dev.voxshift.hook;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import dev.voxshift.core.wire.Wire;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Lives inside a hooked app process. One per AudioRecord. Sends the captured int16 PCM to the
 * VoxShift app over loopback and gets converted audio of the same length back.
 *
 * Policy:
 *  - VoxShift not running (never reached)     -> PASS: the app keeps the real microphone.
 *  - connection lost unexpectedly             -> SILENCE for GRACE_MS, then PASS.
 *  - server says goodbye (user pressed stop)  -> PASS immediately.
 */
final class BridgeClient {
    static final int TCP_PORT = 47123;
    static final String LOCAL_NAME = "voxshift.bridge";

    static final int PASS = 0;
    static final int PROCESSED = 1;
    static final int SILENCE = 2;

    private static final long RETRY_MS = 1500;
    private static final long GRACE_MS = 3000;
    private static final int IO_TIMEOUT_MS = 150;
    private static final int HANDSHAKE_TIMEOUT_MS = 5000;
    private static final long LOG_EVERY_MS = 30_000;

    private final String pkg;
    private final int sampleRate;
    private final int channels;

    private Closeable sock;
    private DataInputStream in;
    private DataOutputStream out;
    private int seq;
    private long nextTryMs;
    private long lostAtMs; // 0 = not in a grace period
    private boolean preferLocal;
    private long lastLogMs;
    private String lastErrors = "";

    BridgeClient(String pkg, int sampleRate, int channels) {
        this.pkg = pkg;
        this.sampleRate = sampleRate;
        this.channels = channels;
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    /** Replaces pcm[0..len) in place when the result is PROCESSED or SILENCE. */
    synchronized int process(byte[] pcm, int len) {
        long now = nowMs();
        if (sock == null && now >= nextTryMs) {
            if (!connect()) nextTryMs = now + RETRY_MS;
        }
        if (sock == null) {
            if (lostAtMs != 0 && now - lostAtMs < GRACE_MS) {
                java.util.Arrays.fill(pcm, 0, len, (byte) 0);
                return SILENCE;
            }
            return PASS;
        }
        try {
            Wire.writeFrame(out, Wire.TYPE_AUDIO, seq, pcm, 0, len);
            out.flush();
            Wire.Frame f = Wire.readFrame(in);
            if (f.type == Wire.TYPE_BYE) {
                close();
                lostAtMs = 0;
                nextTryMs = now + RETRY_MS;
                return PASS;
            }
            if (f.type != Wire.TYPE_AUDIO || f.seq != seq || f.payload.length != len) {
                throw new IOException("desync");
            }
            seq++;
            System.arraycopy(f.payload, 0, pcm, 0, len);
            lostAtMs = 0;
            return PROCESSED;
        } catch (IOException e) {
            close();
            lostAtMs = now;
            nextTryMs = now + RETRY_MS;
            java.util.Arrays.fill(pcm, 0, len, (byte) 0);
            return SILENCE;
        }
    }

    private boolean connect() {
        boolean[] order = preferLocal ? new boolean[]{true, false} : new boolean[]{false, true};
        lastErrors = "";
        for (boolean local : order) {
            if (tryConnect(local)) {
                preferLocal = local;
                return true;
            }
        }
        long now = nowMs();
        if (now - lastLogMs > LOG_EVERY_MS) {
            lastLogMs = now;
            android.util.Log.w("VoxShiftHook", pkg + ": cannot reach VoxShift:" + lastErrors);
        }
        return false;
    }

    private boolean tryConnect(boolean local) {
        Closeable s = null;
        try {
            InputStream is;
            OutputStream os;
            if (local) {
                LocalSocket ls = new LocalSocket();
                s = ls;
                ls.connect(new LocalSocketAddress(LOCAL_NAME, LocalSocketAddress.Namespace.ABSTRACT));
                ls.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
                is = ls.getInputStream();
                os = ls.getOutputStream();
            } else {
                Socket ts = new Socket();
                s = ts;
                ts.connect(new InetSocketAddress("127.0.0.1", TCP_PORT), 100);
                ts.setTcpNoDelay(true);
                ts.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
                is = ts.getInputStream();
                os = ts.getOutputStream();
            }
            DataOutputStream o = new DataOutputStream(new BufferedOutputStream(os, 16384));
            DataInputStream i = new DataInputStream(is);
            Wire.writeHello(o, new Wire.Hello(pkg, sampleRate, channels));
            if (Wire.readReply(i) != Wire.STATUS_OK) throw new IOException("refused");
            if (local) ((LocalSocket) s).setSoTimeout(IO_TIMEOUT_MS);
            else ((Socket) s).setSoTimeout(IO_TIMEOUT_MS);
            sock = s;
            out = o;
            in = i;
            seq = 0;
            return true;
        } catch (Throwable t) {
            lastErrors += (local ? " local:" : " tcp:") + t.getClass().getSimpleName() + "(" + t.getMessage() + ")";
            if (s != null) {
                try { s.close(); } catch (IOException ignored) { }
            }
            return false;
        }
    }

    synchronized void close() {
        Closeable s = sock;
        sock = null;
        in = null;
        out = null;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    /** Called when the AudioRecord is released: leave quietly, no grace period. */
    synchronized void release() {
        close();
        lostAtMs = 0;
    }
}
