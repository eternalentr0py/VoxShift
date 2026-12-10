package dev.voxshift.app.bridge

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import dev.voxshift.app.engine.EngineFactory
import dev.voxshift.app.settings.SettingsStore
import dev.voxshift.core.pipeline.StreamPipeline
import kotlin.concurrent.thread

/**
 * "Hear myself": records the microphone inside VoxShift itself, runs it through the selected
 * engine and plays it back. Lets you check an engine without LSPosed. Use headphones.
 * This app's own AudioRecord is never hooked.
 */
class MonitorLoop(
    private val store: SettingsStore,
    private val hub: StatsHub,
) {
    @Volatile private var running = false
    private val runId = java.util.concurrent.atomic.AtomicInteger(0)

    val isRunning: Boolean get() = running

    @SuppressLint("MissingPermission") // the caller checks RECORD_AUDIO first
    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val rate = 16000
        val minIn = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val minOut = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minIn <= 0 || minOut <= 0) {
            hub.log("Monitor: audio device not available")
            return false
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, minIn * 4,
            )
        } catch (e: Exception) {
            hub.log("Monitor: could not open the microphone (${e.message})")
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            hub.log("Monitor: microphone not initialised (permission?)")
            return false
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minOut * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        val myRun = runId.incrementAndGet()
        running = true
        thread(name = "vx-monitor", isDaemon = true) {
            var pipeline = StreamPipeline(EngineFactory.build(store.flow.value), rate, 1)
            var version = store.engineVersion.get()
            var sentPitch = Float.NaN
            val buf = ByteArray(640) // 20 ms
            try {
                rec.startRecording()
                track.play()
                while (running && runId.get() == myRun) {
                    var got = 0
                    while (got < buf.size && running && runId.get() == myRun) {
                        val r = rec.read(buf, got, buf.size - got)
                        if (r <= 0) break
                        got += r
                    }
                    if (got < buf.size) break

                    val v = store.engineVersion.get()
                    if (v != version) {
                        version = v
                        pipeline.close()
                        pipeline = StreamPipeline(EngineFactory.build(store.flow.value), rate, 1)
                        sentPitch = Float.NaN
                    }
                    val pitch = store.flow.value.pitch
                    if (pitch != sentPitch) {
                        sentPitch = pitch
                        pipeline.setParam("pitch", pitch.toDouble())
                    }
                    val out = pipeline.process(buf, 0, buf.size)
                    track.write(out, 0, out.size)
                    hub.setMonitorLevel(pipeline.outputLevel())
                }
            } catch (t: Throwable) {
                hub.log("Monitor stopped: ${t.message}")
            } finally {
                runCatching { rec.stop() }
                rec.release()
                runCatching { track.stop() }
                track.release()
                pipeline.close()
                hub.setMonitorLevel(0f)
                if (runId.get() == myRun) running = false
            }
        }
        return true
    }

    @Synchronized
    fun stop() {
        running = false
        runId.incrementAndGet()
    }
}
