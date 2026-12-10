package dev.voxshift.app.root

import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The only place VoxShift talks to `su`. It refuses to run anything that is not on the fixed
 * read-only list in [Diagnostics.ALLOWED], and keeps a visible log of every command.
 */
object RootShell {
    data class Result(val ok: Boolean, val out: String, val err: String)

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history: StateFlow<List<String>> = _history.asStateFlow()

    private fun record(line: String) {
        _history.value = (listOf(line) + _history.value).take(100)
    }

    fun runReadOnly(cmd: String, timeoutMs: Long = 5000): Result {
        require(cmd in Diagnostics.ALLOWED) { "command not on the read-only list: $cmd" }
        record("su -c \"$cmd\"")
        return try {
            val p = ProcessBuilder("su", "-c", cmd).start()
            val out = StringBuilder()
            val err = StringBuilder()
            val t1 = thread(isDaemon = true) { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } }
            val t2 = thread(isDaemon = true) { p.errorStream.bufferedReader().forEachLine { err.appendLine(it) } }
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                p.destroyForcibly()
                return Result(false, "", "timed out")
            }
            t1.join(500)
            t2.join(500)
            Result(p.exitValue() == 0, out.toString().trim(), err.toString().trim())
        } catch (e: Exception) {
            Result(false, "", e.message ?: "su is not available")
        }
    }
}
