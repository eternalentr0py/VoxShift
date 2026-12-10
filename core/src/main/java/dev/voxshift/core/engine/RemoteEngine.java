package dev.voxshift.core.engine;

import dev.voxshift.core.audio.Pcm;
import dev.voxshift.core.wire.Wire;

import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Sends audio blocks to a VoxShift server (see server/voxshift_server.py) over the wire protocol
 * and plays back what it returns. The model runs on the server, e.g. on a PC with a GPU.
 */
public final class RemoteEngine extends AsyncEngine {
    private final String host;
    private final int port;
    private final boolean tls;
    private final Map<String, String> pending = new ConcurrentHashMap<>();
    private Socket sock;
    private DataInputStream in;
    private DataOutputStream out;
    private int seq;
    private long nextConnectAt;
    private volatile String connState = "connecting...";

    public RemoteEngine(String host, int port, boolean tls, int rate, int block,
                        int prefillBlocks, boolean failOpen) {
        super("Cloud AI", rate, block, prefillBlocks, failOpen);
        this.host = host;
        this.port = port;
        this.tls = tls;
        startWorker();
    }

    @Override
    public void setParam(String key, double value) {
        pending.put(key, Double.toString(value));
    }

    @Override
    protected float[] convert(float[] block) throws Exception {
        try {
            ensureConnected();
            if (!pending.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> e : pending.entrySet()) {
                    sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
                    pending.remove(e.getKey(), e.getValue());
                }
                byte[] p = sb.toString().getBytes(StandardCharsets.UTF_8);
                Wire.writeFrame(out, Wire.TYPE_CONTROL, seq++, p, 0, p.length);
            }
            byte[] pcm = Pcm.floatToBytes(block, block.length);
            int mySeq = seq++;
            Wire.writeFrame(out, Wire.TYPE_AUDIO, mySeq, pcm, 0, pcm.length);
            out.flush();
            Wire.Frame f = Wire.readFrame(in);
            if (f.type != Wire.TYPE_AUDIO || f.seq != mySeq || f.payload.length != pcm.length) {
                throw new IOException("unexpected reply from server");
            }
            connState = "connected";
            return Pcm.bytesToFloat(f.payload, 0, f.payload.length);
        } catch (IOException e) {
            closeSocket();
            nextConnectAt = System.currentTimeMillis() + 2000;
            connState = "offline: " + e.getMessage();
            throw e;
        }
    }

    private void ensureConnected() throws IOException {
        if (sock != null) return;
        if (System.currentTimeMillis() < nextConnectAt) throw new IOException("waiting to reconnect");
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), 2000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(3000);
            if (tls) {
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(s, host, port, true);
                ssl.startHandshake();
                s = ssl;
            }
            DataOutputStream o = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 8192));
            DataInputStream i = new DataInputStream(s.getInputStream());
            Wire.writeHello(o, new Wire.Hello("voxshift.app", sampleRate(), 1));
            int status = Wire.readReply(i);
            if (status != Wire.STATUS_OK) throw new IOException("server refused the connection");
            sock = s;
            out = o;
            in = i;
            seq = 0;
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    private void closeSocket() {
        Socket s = sock;
        sock = null;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    @Override
    public String status() {
        String base = super.status();
        return "ok".equals(base) ? connState : connState + " / " + base;
    }

    @Override
    protected void onWorkerClosed() {
        closeSocket();
    }
}
