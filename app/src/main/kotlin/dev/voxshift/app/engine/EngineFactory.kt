package dev.voxshift.app.engine

import dev.voxshift.app.settings.EngineKind
import dev.voxshift.app.settings.VoxSettings
import dev.voxshift.core.engine.GranularPitchEngine
import dev.voxshift.core.engine.PassthroughEngine
import dev.voxshift.core.engine.RemoteEngine
import dev.voxshift.core.engine.RvcEngine
import dev.voxshift.core.rvc.RvcConfig
import dev.voxshift.core.engine.SilenceEngine
import dev.voxshift.core.engine.VoiceEngine
import kotlin.math.ceil
import kotlin.math.max

object EngineFactory {
    /** Rate of the built-in test shifter and of the cloud engine. On-device models choose their own. */
    const val RATE = 16000
    private const val TEST_BLOCK = 320   // 20 ms
    private const val CLOUD_BLOCK = 640  // 40 ms

    fun build(s: VoxSettings): VoiceEngine {
        return try {
            when (s.engine) {
                EngineKind.TEST -> GranularPitchEngine(RATE, TEST_BLOCK, s.pitch.toDouble())

                EngineKind.CLOUD -> {
                    if (s.cloudHost.isBlank()) {
                        fallback(s, "Enter the server address first")
                    } else {
                        val blockMs = 1000 * CLOUD_BLOCK / RATE
                        val prefill = max(0, ceil(s.bufferMs / blockMs.toDouble()).toInt() - 1)
                        RemoteEngine(
                            s.cloudHost.trim(), s.cloudPort, s.cloudTls,
                            RATE, CLOUD_BLOCK, prefill, s.failOpen,
                        ).also { it.setParam("pitch", s.pitch.toDouble()) }
                    }
                }

                EngineKind.RVC -> {
                    val models = RvcModelCache.modelsFor(s)
                    if (models == null) {
                        fallback(s, RvcModelCache.status.value.message.ifBlank { "Loading models…" })
                    } else {
                        val cfg = RvcConfig.preset(s.rvcPreset)
                        val prefill = max(1, ceil(s.bufferMs / cfg.blockMs.toDouble()).toInt())
                        RvcEngine(models, false, cfg, prefill, s.failOpen)
                            .also { it.setParam("pitch", s.pitch.toDouble()) }
                    }
                }
            }
        } catch (t: Throwable) {
            fallback(s, t.message ?: t.javaClass.simpleName)
        }
    }

    /** Silence by default so a broken setup never sends the real voice; unless the user opted in. */
    private fun fallback(s: VoxSettings, reason: String): VoiceEngine =
        if (s.failOpen) PassthroughEngine(RATE, TEST_BLOCK) else SilenceEngine(RATE, TEST_BLOCK, reason)
}
