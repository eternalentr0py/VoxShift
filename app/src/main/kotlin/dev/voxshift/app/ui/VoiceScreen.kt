package dev.voxshift.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.voxshift.app.VoxRuntime
import dev.voxshift.app.bridge.ConnectionTester
import dev.voxshift.app.settings.EngineKind
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun VoiceScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = VoxRuntime.store
    val settings by store.flow.collectAsStateWithLifecycle()
    val hub by VoxRuntime.hub.state.collectAsStateWithLifecycle()

    var monitoring by remember { mutableStateOf(VoxRuntime.monitor.isRunning) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var hostText by remember { mutableStateOf(settings.cloudHost) }
    var portText by remember { mutableStateOf(settings.cloudPort.toString()) }

    LaunchedEffect(Unit) {
        while (true) {
            monitoring = VoxRuntime.monitor.isRunning
            delay(500)
        }
    }

    LaunchedEffect(hostText) {
        delay(600)
        store.update { it.copy(cloudHost = hostText.trim()) }
    }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        VoxRuntime.startService(ctx) // runs with or without the notification
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) monitoring = VoxRuntime.monitor.start()
    }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            copyToModels(ctx, uri)?.let { path -> store.update { it.copy(modelPath = path) } }
        }
    }
    val configPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            copyToModels(ctx, uri)?.let { path -> store.update { it.copy(modelConfigPath = path) } }
        }
    }

    fun togglePower() {
        if (hub.running) {
            VoxRuntime.stopService(ctx)
        } else if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            VoxRuntime.startService(ctx)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Gap(8.dp)
        Text("VoxShift", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("AI voice conversion for apps you choose", color = VX.TextLo)
        Pill("Runtime only · nothing written to /system", VX.Mint)

        PowerOrb(running = hub.running, level = hub.level, onClick = ::togglePower)

        val n = hub.sessions.size
        Text(
            when {
                !hub.running -> "Off"
                n == 0 -> "Ready · waiting for an app"
                n == 1 -> "Converting the voice in 1 app"
                else -> "Converting the voice in $n apps"
            },
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (!hub.running) Text("Tap the button to start the voice bridge", color = VX.TextLo, fontSize = 13.sp)
        hub.bridgeError?.let { Text(it, color = VX.Rose, fontSize = 13.sp) }

        // ---------------------------------------------------------------- engine choice
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Voice engine")

            EngineCard(
                title = "Cloud AI",
                description = "A voice model running on your PC or server. Best quality; needs a network path to it.",
                ready = settings.cloudHost.isNotBlank(),
                selected = settings.engine == EngineKind.CLOUD,
                onSelect = { store.update { it.copy(engine = EngineKind.CLOUD) } },
            ) {
                OutlinedTextField(
                    value = hostText,
                    onValueChange = { hostText = it },
                    label = { Text("Server address") },
                    placeholder = { Text("192.168.1.20") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { t ->
                        portText = t.filter { it.isDigit() }.take(5)
                        portText.toIntOrNull()?.let { p -> store.update { it.copy(cloudPort = p.coerceIn(1, 65535)) } }
                    },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(
                    "Encrypt with TLS",
                    "Use when the server was started with --tls-cert. Otherwise use a VPN or your home network.",
                    settings.cloudTls,
                ) { v -> store.update { it.copy(cloudTls = v) } }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        enabled = !testing,
                        onClick = {
                            testing = true
                            testResult = null
                            scope.launch(Dispatchers.IO) {
                                val r = ConnectionTester.test(hostText, portText.toIntOrNull() ?: 0, settings.cloudTls)
                                testResult = r
                                testing = false
                            }
                        },
                    ) { Text(if (testing) "Testing…" else "Test connection") }
                    testResult?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Connected")) VX.Mint else VX.Rose) }
                }
            }

            EngineCard(
                title = "On-device AI",
                description = "A streaming ONNX voice model running on this phone. You supply the model; see docs/ONDEVICE_MODELS.md.",
                ready = settings.modelPath.isNotBlank() && settings.modelConfigPath.isNotBlank(),
                selected = settings.engine == EngineKind.ONNX,
                onSelect = { store.update { it.copy(engine = EngineKind.ONNX) } },
            ) {
                FileRow("Model (.onnx)", settings.modelPath) { modelPicker.launch(arrayOf("*/*")) }
                FileRow("Model config (.json)", settings.modelConfigPath) { configPicker.launch(arrayOf("application/json", "*/*")) }
            }

            EngineCard(
                title = "Test shifter",
                description = "Built-in pitch shifter. Not AI. It exists to prove the audio path works before you set up a model.",
                ready = true,
                selected = settings.engine == EngineKind.TEST,
                onSelect = { store.update { it.copy(engine = EngineKind.TEST) } },
            ) {}
        }

        // ---------------------------------------------------------------- tuning
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Tuning")
            VxCard {
                val p = settings.pitch
                LabeledSlider(
                    label = "Pitch / depth",
                    valueText = (if (p > 0) "+" else "") + p.toInt() + " st",
                    value = p,
                    range = -12f..12f,
                    steps = 23,
                ) { v -> store.update { it.copy(pitch = Math.round(v).toFloat()) } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Preset("Deep", -6f, p) { v -> store.update { it.copy(pitch = v) } }
                    Preset("Natural", 0f, p) { v -> store.update { it.copy(pitch = v) } }
                    Preset("Bright", 4f, p) { v -> store.update { it.copy(pitch = v) } }
                }
                if (settings.engine != EngineKind.TEST) {
                    LabeledSlider(
                        label = "Buffer",
                        valueText = "${settings.bufferMs} ms",
                        value = settings.bufferMs.toFloat(),
                        range = 80f..800f,
                        steps = 17,
                    ) { v -> store.update { it.copy(bufferMs = (Math.round(v / 40f) * 40)) } }
                    Text(
                        "Bigger buffer = fewer dropouts, more delay. AI engines need time to think.",
                        color = VX.TextLo, fontSize = 12.sp,
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Privacy")
            VxCard {
                SwitchRow(
                    "Send my real voice if conversion fails",
                    "Off (recommended): apps hear silence instead of your real voice when the engine breaks.",
                    settings.failOpen,
                ) { v -> store.update { it.copy(failOpen = v) } }
                Text(
                    "If VoxShift is not running at all, apps in the LSPosed scope simply use your real microphone.",
                    color = VX.TextLo, fontSize = 12.sp,
                )
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Try it")
            VxCard {
                SwitchRow(
                    "Hear myself",
                    "Plays your converted voice through this phone. Use headphones, or it will feed back.",
                    monitoring,
                ) { on ->
                    if (!on) {
                        VoxRuntime.monitor.stop()
                        monitoring = false
                    } else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        monitoring = VoxRuntime.monitor.start()
                    } else {
                        micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }
        }
        Gap(24.dp)
    }
}

@Composable
private fun EngineCard(
    title: String,
    description: String,
    ready: Boolean,
    selected: Boolean,
    onSelect: () -> Unit,
    body: @Composable () -> Unit,
) {
    VxCard(selected = selected, onClick = onSelect) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (selected) Pill("Selected", VX.Violet, Modifier.padding(end = 6.dp))
            Pill(if (ready) "Ready" else "Needs setup", if (ready) VX.Mint else VX.Amber)
        }
        Text(description, color = VX.TextLo, fontSize = 13.sp)
        if (selected) body()
    }
}

@Composable
private fun FileRow(label: String, path: String, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium)
            Text(
                if (path.isBlank()) "Nothing chosen" else File(path).name,
                color = if (path.isBlank()) VX.Amber else VX.TextLo,
                fontSize = 13.sp,
            )
        }
        Button(onClick = onPick) { Text(if (path.isBlank()) "Choose" else "Change") }
    }
}

@Composable
private fun Preset(label: String, value: Float, current: Float, onPick: (Float) -> Unit) {
    val on = current == value
    OutlinedButton(onClick = { onPick(value) }) {
        Text(label, color = if (on) VX.Cyan else VX.TextHi, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}

/** Copies a picked file into the app's private storage and returns its path. */
private fun copyToModels(ctx: Context, uri: Uri): String? {
    return try {
        var name = "model"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0) ?: name
        }
        name = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = File(ctx.filesDir, "models").apply { mkdirs() }
        val dest = File(dir, name)
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { out -> input.copyTo(out) }
        }
        dest.absolutePath
    } catch (e: Exception) {
        VoxRuntime.hub.log("Import failed: ${e.message}")
        null
    }
}
