package dev.voxshift.app

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.voxshift.app.bridge.BridgeServer
import dev.voxshift.app.bridge.MonitorLoop
import dev.voxshift.app.bridge.StatsHub
import dev.voxshift.app.service.VoiceService
import dev.voxshift.app.settings.SettingsStore

/** Process-wide singletons shared by the UI and the foreground service. */
object VoxRuntime {
    private var started = false

    lateinit var store: SettingsStore
        private set
    lateinit var hub: StatsHub
        private set
    lateinit var monitor: MonitorLoop
        private set
    private lateinit var bridge: BridgeServer

    @Synchronized
    fun init(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        store = SettingsStore(app)
        dev.voxshift.app.engine.RvcModelCache.onChange = { store.bumpEngines() }
        hub = StatsHub()
        bridge = BridgeServer(store, hub)
        monitor = MonitorLoop(store, hub)
    }

    fun startBridge() = bridge.start()

    fun stopBridge() = bridge.stop()

    fun startService(context: Context) {
        init(context)
        ContextCompat.startForegroundService(context, Intent(context, VoiceService::class.java))
    }

    fun stopService(context: Context) {
        init(context)
        context.startService(Intent(context, VoiceService::class.java).setAction(VoiceService.ACTION_STOP))
    }
}
