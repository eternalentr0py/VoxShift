package dev.voxshift.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voxshift.core.audio.Pcm;
import dev.voxshift.core.engine.RemoteEngine;
import dev.voxshift.core.pipeline.StreamPipeline;

import java.io.BufferedReader;
import java.io.InputStreamReader;

import org.junit.jupiter.api.Test;

/**
 * End-to-end check of the Java client against the real Python server. Runs only when the
 * environment variable VOXSHIFT_SERVER_PY points at server/voxshift_server.py.
 */
public class RemoteEngineIT {

    @Test
    public void javaClientTalksToPythonServer() throws Exception {
        String script = System.getenv("VOXSHIFT_SERVER_PY");
        if (script == null || script.isEmpty()) {
            System.out.println("  (skipped: VOXSHIFT_SERVER_PY not set)");
            return;
        }
        Process proc = new ProcessBuilder("python3", script, "--converter", "pitch", "--port", "0")
                .redirectErrorStream(true).start();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()));
            String line = r.readLine();
            assertTrue(line != null && line.startsWith("LISTENING "), "server said: " + line);
            int port = Integer.parseInt(line.split(" ")[1]);

            int rate = 48000;
            RemoteEngine engine = new RemoteEngine("127.0.0.1", port, false, 16000, 640, 3, false);
            engine.setParam("pitch", -5);
            StreamPipeline p = new StreamPipeline(engine, rate, 1);

            int seconds = 3;
            float[] x = CoreTests.sine(220, rate, rate * seconds, 0.5);
            byte[] in = Pcm.floatToBytes(x, x.length);
            byte[] out = new byte[in.length];
            int chunk = 960 * 2; // 20 ms of 48 kHz mono
            for (int o = 0; o + chunk <= in.length; o += chunk) {
                byte[] res = p.process(in, o, chunk);
                System.arraycopy(res, 0, out, o, chunk);
                Thread.sleep(20);
            }
            float[] y = Pcm.bytesToFloat(out, 0, out.length);
            double want = 220 * Math.pow(2, -5 / 12.0);
            double got = CoreTests.freq(y, rate, rate * seconds - 2000, rate);
            assertEquals(want, got, want * 0.03, "pitch through the server, status=" + engine.status());
            assertTrue(Pcm.rms(y, y.length) > 0.15f, "output is audible");
            assertTrue(engine.underruns() < 10, "underruns " + engine.underruns());
            p.close();
        } finally {
            proc.destroy();
        }
    }
}
