package dev.voxshift.app.bridge

import dev.voxshift.core.wire.Wire
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object ConnectionTester {
    /** Blocking; call from a background thread. */
    fun test(host: String, port: Int, tls: Boolean): String {
        if (host.isBlank()) return "Enter an address first"
        var sock: Socket? = null
        return try {
            var s = Socket()
            sock = s
            s.connect(InetSocketAddress(host.trim(), port), 3000)
            s.soTimeout = 3000
            if (tls) {
                val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(s, host.trim(), port, true) as SSLSocket
                ssl.startHandshake()
                s = ssl
                sock = s
            }
            val out = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            val inp = DataInputStream(s.getInputStream())
            Wire.writeHello(out, Wire.Hello("voxshift.app", 16000, 1))
            when (Wire.readReply(inp)) {
                Wire.STATUS_OK -> "Connected. The server is ready."
                else -> "The server answered but refused the connection (busy?)."
            }
        } catch (e: Exception) {
            "Failed: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            runCatching { sock?.close() }
        }
    }
}
