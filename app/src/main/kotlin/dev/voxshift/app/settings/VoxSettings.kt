package dev.voxshift.app.settings

import android.content.Context
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class EngineKind { TEST, RVC, CLOUD }

data class VoxSettings(
    val engine: EngineKind = EngineKind.TEST,
    /** Semitones. Used by the test shifter, and sent to AI engines that understand "pitch". */
    val pitch: Float = -5f,
    /** Jitter buffer for engines that run slowly (cloud, on-device neural nets). */
    val bufferMs: Int = 240,
    /** If the engine fails: false = send silence, true = send the real voice. */
    val failOpen: Boolean = false,
    val cloudHost: String = "",
    val cloudPort: Int = 47200,
    val cloudTls: Boolean = false,
    /** On-device RVC: voice model, ContentVec/HuBERT and RMVPE (all .onnx). */
    val rvcModelPath: String = "",
    val hubertPath: String = "",
    val rmvpePath: String = "",
    /** 0 = Fast, 1 = Balanced, 2 = Quality. */
    val rvcPreset: Int = 1,
    /** 0 = CPU, 1 = XNNPACK, 2 = NNAPI. */
    val accel: Int = 0,
) {
    /** Everything except live parameters; when this changes engines must be rebuilt. */
    fun engineKey(): String =
        listOf(engine, bufferMs, failOpen, cloudHost, cloudPort, cloudTls, rvcModelPath, hubertPath, rmvpePath, rvcPreset, accel)
            .joinToString("|")
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("voxshift", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())

    val flow: StateFlow<VoxSettings> = state.asStateFlow()

    /** Bumped whenever a change requires running engines to be rebuilt. */
    val engineVersion = AtomicInteger(0)

    /** Forces running engines to be rebuilt, e.g. when models finished loading. */
    fun bumpEngines() {
        engineVersion.incrementAndGet()
    }

    @Synchronized
    fun update(block: (VoxSettings) -> VoxSettings) {
        val old = state.value
        val new = block(old)
        if (new == old) return
        state.value = new
        if (new.engineKey() != old.engineKey()) engineVersion.incrementAndGet()
        save(new)
    }

    private fun load(): VoxSettings {
        val d = VoxSettings()
        return VoxSettings(
            engine = runCatching { EngineKind.valueOf(prefs.getString("engine", d.engine.name)!!.replace("ONNX", "RVC")) }
                .getOrDefault(d.engine),
            pitch = prefs.getFloat("pitch", d.pitch),
            bufferMs = prefs.getInt("bufferMs", d.bufferMs),
            failOpen = prefs.getBoolean("failOpen", d.failOpen),
            cloudHost = prefs.getString("cloudHost", d.cloudHost) ?: "",
            cloudPort = prefs.getInt("cloudPort", d.cloudPort),
            cloudTls = prefs.getBoolean("cloudTls", d.cloudTls),
            rvcModelPath = prefs.getString("rvcModelPath", d.rvcModelPath) ?: "",
            hubertPath = prefs.getString("hubertPath", d.hubertPath) ?: "",
            rmvpePath = prefs.getString("rmvpePath", d.rmvpePath) ?: "",
            rvcPreset = prefs.getInt("rvcPreset", d.rvcPreset).coerceIn(0, 2),
            accel = prefs.getInt("accel", d.accel).coerceIn(0, 2),
        )
    }

    private fun save(s: VoxSettings) {
        prefs.edit()
            .putString("engine", s.engine.name)
            .putFloat("pitch", s.pitch)
            .putInt("bufferMs", s.bufferMs)
            .putBoolean("failOpen", s.failOpen)
            .putString("cloudHost", s.cloudHost)
            .putInt("cloudPort", s.cloudPort)
            .putBoolean("cloudTls", s.cloudTls)
            .putString("rvcModelPath", s.rvcModelPath)
            .putString("hubertPath", s.hubertPath)
            .putString("rmvpePath", s.rmvpePath)
            .putInt("rvcPreset", s.rvcPreset)
            .putInt("accel", s.accel)
            .apply()
    }
}
