package dev.voxshift.app.bridge

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Live counters for one connected app (written by its connection thread). */
class SessionStats(
    val id: Long,
    val pkg: String,
    val rate: Int,
    val channels: Int,
    val transport: String,
    val startedAt: Long,
) {
    @Volatile var inLevel = 0f
    @Volatile var outLevel = 0f
    @Volatile var underruns = 0L
    @Volatile var latencyMs = 0
    @Volatile var frames = 0L
    @Volatile var engineName = ""
    @Volatile var engineStatus = "ok"
}

data class SessionSnapshot(
    val id: Long,
    val pkg: String,
    val rate: Int,
    val channels: Int,
    val transport: String,
    val startedAt: Long,
    val inLevel: Float,
    val outLevel: Float,
    val underruns: Long,
    val latencyMs: Int,
    val frames: Long,
    val engineName: String,
    val engineStatus: String,
)

data class HubState(
    val running: Boolean = false,
    val sessions: List<SessionSnapshot> = emptyList(),
    /** Output level of the busiest session or the monitor, 0..1. */
    val level: Float = 0f,
    val bridgeError: String? = null,
    val everConnected: Boolean = false,
    val log: List<String> = emptyList(),
)

/** Collects what the UI shows. Publishing is throttled to about 10 Hz. */
class StatsHub {
    private val sessions = ConcurrentHashMap<Long, SessionStats>()
    private val ids = AtomicLong(0)
    private val lock = Any()
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val _state = MutableStateFlow(HubState())

    val state: StateFlow<HubState> = _state.asStateFlow()

    @Volatile private var running = false
    @Volatile private var bridgeError: String? = null
    @Volatile private var everConnected = false
    @Volatile private var monitorLevel = 0f
    @Volatile private var lastPublish = 0L

    fun log(msg: String) {
        synchronized(lock) {
            lines.addFirst("${fmt.format(Date())}  $msg")
            while (lines.size > 200) lines.removeLast()
        }
        publish()
    }

    fun setRunning(value: Boolean) {
        running = value
        if (value) bridgeError = null
        publish()
    }

    fun setBridgeError(message: String?) {
        bridgeError = message
        if (message != null) log(message) else publish()
    }

    fun setMonitorLevel(level: Float) {
        monitorLevel = level
        touch()
    }

    fun openSession(pkg: String, rate: Int, channels: Int, transport: String): SessionStats {
        val s = SessionStats(ids.incrementAndGet(), pkg, rate, channels, transport, System.currentTimeMillis())
        sessions[s.id] = s
        everConnected = true
        log("$pkg connected ($rate Hz, ${channels}ch, $transport)")
        return s
    }

    fun closeSession(s: SessionStats) {
        sessions.remove(s.id)
        log("${s.pkg} disconnected")
    }

    /** Cheap to call from audio threads. */
    fun touch() {
        val now = System.currentTimeMillis()
        if (now - lastPublish >= 100) publish()
    }

    private fun publish() {
        lastPublish = System.currentTimeMillis()
        val snaps = sessions.values.sortedBy { it.id }.map {
            SessionSnapshot(
                it.id, it.pkg, it.rate, it.channels, it.transport, it.startedAt,
                it.inLevel, it.outLevel, it.underruns, it.latencyMs, it.frames,
                it.engineName, it.engineStatus,
            )
        }
        val level = maxOf(monitorLevel, snaps.maxOfOrNull { it.outLevel } ?: 0f)
        val log = synchronized(lock) { lines.toList() }
        _state.value = HubState(running, snaps, level, bridgeError, everConnected, log)
    }
}
