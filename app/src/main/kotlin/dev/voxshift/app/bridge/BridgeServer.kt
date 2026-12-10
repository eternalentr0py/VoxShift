package dev.voxshift.app.bridge

import android.net.LocalSocket
import android.net.LocalServerSocket
import android.net.LocalSocketAddress
import dev.voxshift.app.engine.EngineFactory
import dev.voxshift.app.settings.SettingsStore
import dev.voxshift.core.pipeline.StreamPipeline
import dev.voxshift.core.wire.Wire
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Accepts connections from hooked apps on 127.0.0.1:47123 and on the abstract local socket
 * "voxshift.bridge", and answers every audio frame with converted audio of the same length.
 */
class BridgeServer(
    private val store: SettingsStore,
    private val hub: StatsHub,
) {
    companion object {
        const val TCP_PORT = 47123
        const val LOCAL_NAME = "voxshift.bridge"
        private const val MAX_CLIENTS = 6
    }

    @Volatile private var running = false
    @Volatile private var tcp: ServerSocket? = null
    @Volatile private var local: LocalServerSocket? = null
    private val clients = AtomicInteger(0)
    private val openSockets = CopyOnWriteArraySet<Closeable>()

    @Synchronized
    fun start() {
        if (running) return
        running = true
        hub.setRunning(true)
        thread(name = "vx-tcp", isDaemon = true) { acceptTcp() }
        thread(name = "vx-local", isDaemon = true) { acceptLocal() }
        hub.log("Bridge started")
    }

    /** Tells connected apps to go back to the real microphone, then closes everything. */
    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        hub.setRunning(false)
        hub.log("Bridge stopped")
        thread(name = "vx-close", isDaemon = true) {
            // Wake blocked accept() calls so the listeners release their ports/names.
            runCatching { Socket(InetAddress.getByName("127.0.0.1"), TCP_PORT).close() }
            runCatching {
                val s = LocalSocket()
                s.connect(LocalSocketAddress(LOCAL_NAME, LocalSocketAddress.Namespace.ABSTRACT))
                s.close()
            }
            runCatching { tcp?.close() }
            runCatching { local?.close() }
            tcp = null
            local = null
            // Clients that are still streaming get a BYE on their next frame; the rest are cut off.
            Thread.sleep(400)
            openSockets.forEach { runCatching { it.close() } }
            openSockets.clear()
        }
    }

    private fun acceptTcp() {
        val server = try {
            ServerSocket(TCP_PORT, 8, InetAddress.getByName("127.0.0.1")).also { tcp = it }
        } catch (e: IOException) {
            hub.setBridgeError("TCP port $TCP_PORT unavailable: ${e.message}")
            return
        }
        while (running) {
            val sock: Socket = try {
                server.accept()
            } catch (e: IOException) {
                break
            }
            thread(name = "vx-client", isDaemon = true) {
                try {
                    sock.tcpNoDelay = true
                    handle(sock.getInputStream(), sock.getOutputStream(), "tcp", sock)
                } catch (e: IOException) {
                    runCatching { sock.close() }
                }
            }
        }
        runCatching { server.close() }
    }

    private fun acceptLocal() {
        val server = try {
            LocalServerSocket(LOCAL_NAME).also { local = it }
        } catch (e: IOException) {
            hub.log("Local socket unavailable (${e.message}); TCP only")
            return
        }
        while (running) {
            val sock: LocalSocket = try {
                server.accept()
            } catch (e: IOException) {
                break
            }
            thread(name = "vx-client", isDaemon = true) {
                try {
                    handle(sock.inputStream, sock.outputStream, "local", sock)
                } catch (e: IOException) {
                    runCatching { sock.close() }
                }
            }
        }
        runCatching { server.close() }
    }

    private fun handle(input: InputStream, output: OutputStream, transport: String, closer: Closeable) {
        openSockets.add(closer)
        var stats: SessionStats? = null
        var pipeline: StreamPipeline? = null
        val pending = AtomicReference<StreamPipeline?>(null)
        try {
            val din = DataInputStream(BufferedInputStream(input, 16384))
            val dout = DataOutputStream(BufferedOutputStream(output, 16384))
            val hello = Wire.readHello(din)
            if (!running || clients.get() >= MAX_CLIENTS) {
                Wire.writeReply(dout, Wire.STATUS_REFUSED)
                return
            }
            clients.incrementAndGet()
            try {
                // Build the first pipeline before answering, so loading a model never eats
                // into the hooked app's per-frame time budget.
                stats = hub.openSession(hello.pkg, hello.sampleRate, hello.channels, transport)
                pipeline = newPipeline(hello, stats)
                Wire.writeReply(dout, Wire.STATUS_OK)

                var version = store.engineVersion.get()
                var rebuilding = false
                var sentPitch = Float.NaN

                while (true) {
                    val f = Wire.readFrame(din)
                    if (!running) {
                        Wire.writeFrame(dout, Wire.TYPE_BYE, f.seq, ByteArray(0), 0, 0)
                        dout.flush()
                        break
                    }
                    if (f.type != Wire.TYPE_AUDIO) continue

                    // Settings changed: build the new engine off this thread, swap when ready.
                    val v = store.engineVersion.get()
                    if (v != version && !rebuilding) {
                        version = v
                        rebuilding = true
                        val st = stats
                        thread(name = "vx-rebuild", isDaemon = true) {
                            pending.set(newPipeline(hello, st))
                        }
                    }
                    pending.getAndSet(null)?.let { fresh ->
                        val old = pipeline
                        pipeline = fresh
                        rebuilding = false
                        sentPitch = Float.NaN
                        if (old != null) thread(isDaemon = true) { old.close() }
                    }

                    val p = pipeline!!
                    val pitch = store.flow.value.pitch
                    if (pitch != sentPitch) {
                        sentPitch = pitch
                        p.setParam("pitch", pitch.toDouble())
                    }

                    val out = p.process(f.payload, 0, f.payload.size)
                    Wire.writeFrame(dout, Wire.TYPE_AUDIO, f.seq, out, 0, out.size)
                    dout.flush()

                    stats.inLevel = p.inputLevel()
                    stats.outLevel = p.outputLevel()
                    stats.underruns = p.underruns() + p.engine().underruns()
                    stats.latencyMs = p.latencyMs()
                    stats.frames = p.frames()
                    stats.engineStatus = p.engine().status()
                    hub.touch()
                }
            } finally {
                clients.decrementAndGet()
            }
        } catch (e: IOException) {
            // client went away
        } catch (t: Throwable) {
            hub.log("Client error: ${t.message}")
        } finally {
            pipeline?.close()
            pending.getAndSet(null)?.close()
            stats?.let { hub.closeSession(it) }
            openSockets.remove(closer)
            runCatching { closer.close() }
        }
    }

    private fun newPipeline(hello: Wire.Hello, stats: SessionStats): StreamPipeline {
        val engine = EngineFactory.build(store.flow.value)
        stats.engineName = engine.name()
        return StreamPipeline(engine, hello.sampleRate, hello.channels)
    }
}
