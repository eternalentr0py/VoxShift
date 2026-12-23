package dev.voxshift.app.engine

import dev.voxshift.app.settings.VoxSettings
import dev.voxshift.core.engine.RvcEngine
import dev.voxshift.core.rvc.RvcConfig
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Loads the three RVC networks once, in the background, and shares them between all client
 * streams. Engines are built with ownsModels=false, so closing an engine never unloads them.
 */
object RvcModelCache {
    enum class Phase { IDLE, LOADING, READY, ERROR }

    data class Status(val phase: Phase = Phase.IDLE, val message: String = "")

    private val state = MutableStateFlow(Status())
    val status: StateFlow<Status> = state.asStateFlow()

    private val benchState = MutableStateFlow<String?>(null)
    /** Result lines of the last benchmark, or a progress note while it runs. */
    val benchmark: StateFlow<String?> = benchState.asStateFlow()

    /** Called (from a background thread) when the loaded models changed and engines must be rebuilt. */
    @Volatile var onChange: (() -> Unit)? = null

    private val lock = Any()
    private var models: OrtRvcModels? = null
    private var loadedKey: String? = null
    private var attemptedKey: String? = null
    private val benchingState = MutableStateFlow(false)
    val benchmarking: StateFlow<Boolean> = benchingState.asStateFlow()

    fun threads(): Int = max(2, min(6, Runtime.getRuntime().availableProcessors() / 2))

    private fun key(s: VoxSettings) = listOf(s.rvcModelPath, s.hubertPath, s.rmvpePath, s.accel).joinToString("|")

    private fun accelOf(i: Int) = OrtRvcModels.Accel.values()[i.coerceIn(0, 2)]

    /**
     * Returns the loaded models if they match the settings. Otherwise starts loading them (once per
     * distinct setting) and returns null; [onChange] fires when loading ends.
     */
    fun modelsFor(s: VoxSettings): OrtRvcModels? {
        val k = key(s)
        synchronized(lock) {
            if (loadedKey == k) {
                val m = models
                if (m != null && state.value.phase != Phase.READY) state.value = Status(Phase.READY, m.info())
                return m
            }
            if (attemptedKey == k) return null
            if (s.rvcModelPath.isBlank() || s.hubertPath.isBlank() || s.rmvpePath.isBlank()) {
                state.value = Status(Phase.ERROR, "Choose the voice model, HuBERT and RMVPE files first")
                return null
            }
            attemptedKey = k
            state.value = Status(Phase.LOADING, "Loading models…")
        }
        Thread({
            var loadedOrNull: OrtRvcModels? = null
            var error: String? = null
            try {
                loadedOrNull = OrtRvcModels.load(s.rvcModelPath, s.hubertPath, s.rmvpePath, accelOf(s.accel), threads())
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
            val loaded = loadedOrNull
            val failure = error
            var oldModels: OrtRvcModels? = null
            var stale = false
            synchronized(lock) {
                if (attemptedKey != k) {
                    stale = true // settings moved on while this was loading; a newer load owns the state
                } else if (loaded != null) {
                    oldModels = models
                    models = loaded
                    loadedKey = k
                    state.value = Status(Phase.READY, loaded.info())
                } else {
                    state.value = Status(Phase.ERROR, failure ?: "Load failed")
                }
            }
            if (stale) {
                loaded?.close()
            } else {
                // close() waits for steps in flight and makes later steps fail cleanly (-> silence until rebuilt)
                val toClose = oldModels
                if (toClose != null) Thread({ Thread.sleep(2500); toClose.close() }, "voxshift-unload").start()
                onChange?.invoke()
            }
        }, "voxshift-load").start()
        return null
    }

    /** Shows a message in the On-device card (e.g. a rejected file). */
    fun report(message: String) {
        state.value = Status(Phase.ERROR, message)
    }

    /** Drops a failed attempt and tries again right away. */
    fun retry(s: VoxSettings) {
        synchronized(lock) { if (loadedKey != attemptedKey) attemptedKey = null }
        modelsFor(s)
    }

    /**
     * Times one streaming step per accelerator against the real models. Runs on the calling thread
     * (use a background one). Returns the index of the fastest accelerator that keeps up with real
     * time, or -1.
     */
    fun runBenchmark(s: VoxSettings): Int {
        if (!benchingState.compareAndSet(false, true)) return -1
        try {
            val cfg = RvcConfig.preset(s.rvcPreset)
            val lines = StringBuilder()
            var best = -1
            var bestMs = Long.MAX_VALUE
            for (i in 0..2) {
                val a = accelOf(i)
                benchState.value = lines.toString() + "Testing $a…"
                var m: OrtRvcModels? = null
                try {
                    m = OrtRvcModels.load(s.rvcModelPath, s.hubertPath, s.rmvpePath, a, threads())
                    val e = RvcEngine(m, false, cfg, 0, false)
                    val times = LongArray(5)
                    try {
                        val blk = FloatArray(e.blockSize()) { n ->
                            (0.3 * Math.sin(2 * Math.PI * 140.0 * n / e.sampleRate()) +
                                0.05 * Math.sin(2 * Math.PI * 1900.0 * n / e.sampleRate())).toFloat()
                        }
                        e.step(blk) // warm-up (kernel selection, allocations)
                        for (r in times.indices) {
                            val t0 = System.nanoTime()
                            e.step(blk)
                            times[r] = (System.nanoTime() - t0) / 1_000_000L
                        }
                    } finally {
                        e.close()
                    }
                    times.sort()
                    val med = times[times.size / 2]
                    val ok = med < cfg.blockMs
                    lines.append("$a: $med ms per ${cfg.blockMs} ms block" + (if (ok) "  ✓ real-time" else "  ✗ too slow") + "\n")
                    if (ok && med < bestMs) { bestMs = med; best = i }
                } catch (t: Throwable) {
                    lines.append("$a: failed (${t.message ?: t.javaClass.simpleName})\n")
                } finally {
                    m?.close()
                }
            }
            lines.append(
                if (best >= 0) "Fastest that keeps up: ${accelOf(best)}"
                else "Nothing keeps up at this preset. Try Fast, or a smaller voice model.",
            )
            benchState.value = lines.toString()
            return best
        } finally {
            benchingState.value = false
        }
    }

    fun clearBenchmark() { benchState.value = null }
}
