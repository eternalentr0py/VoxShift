package dev.voxshift.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.voxshift.app.VoxRuntime
import dev.voxshift.app.bridge.SessionSnapshot
import dev.voxshift.app.root.Diagnostics
import dev.voxshift.app.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun ActivityScreen() {
    val scope = rememberCoroutineScope()
    val hub by VoxRuntime.hub.state.collectAsStateWithLifecycle()
    val rootLog by RootShell.history.collectAsStateWithLifecycle()
    var hookLog by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Gap(8.dp)
        Text("Activity", fontSize = 28.sp, fontWeight = FontWeight.Bold)

        SectionTitle("Connected apps")
        if (hub.sessions.isEmpty()) {
            VxCard {
                Text(if (hub.running) "No app is recording right now." else "The bridge is off.", fontWeight = FontWeight.Medium)
                Text(
                    "An app appears here when it starts recording while ticked in LSPosed. If nothing shows up, " +
                        "force-stop the app and open it again.",
                    color = VX.TextLo, fontSize = 13.sp,
                )
            }
        } else {
            hub.sessions.forEach { SessionCard(it) }
        }

        SectionTitle("Events")
        VxCard {
            if (hub.log.isEmpty()) Text("Nothing yet.", color = VX.TextLo)
            hub.log.take(25).forEach { Mono(it) }
        }

        SectionTitle("Hook log")
        VxCard {
            Text("What the hook reported from inside the apps (read from logcat with root).", color = VX.TextLo, fontSize = 13.sp)
            OutlinedButton(
                enabled = !loading,
                onClick = {
                    loading = true
                    scope.launch(Dispatchers.IO) {
                        hookLog = Diagnostics.hookLog()
                        loading = false
                    }
                },
            ) { Text(if (loading) "Reading…" else "Load hook log") }
            hookLog?.let { Mono(it.lines().takeLast(40).joinToString("\n")) }
        }

        SectionTitle("Root commands run")
        VxCard {
            Text(
                "Every command VoxShift has sent to su. All of them only read information.",
                color = VX.TextLo, fontSize = 13.sp,
            )
            if (rootLog.isEmpty()) Text("None yet.", color = VX.TextLo)
            rootLog.take(30).forEach { Mono(it) }
        }
        Gap(24.dp)
    }
}

@Composable
private fun SessionCard(s: SessionSnapshot) {
    VxCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(s.pkg, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Pill(s.transport, VX.Cyan)
        }
        Text(
            "${s.engineName} · ${s.rate} Hz · ${s.channels} ch · ~${s.latencyMs} ms delay",
            color = VX.TextLo, fontSize = 13.sp,
        )
        LevelBar("Mic in", s.inLevel, VX.Cyan)
        LevelBar("Voice out", s.outLevel, VX.Violet)
        val ok = s.engineStatus.startsWith("ok") || s.engineStatus == "connected"
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(s.engineStatus.take(40), if (ok) VX.Mint else VX.Amber)
            if (s.underruns > 0) Pill("${s.underruns} dropouts", VX.Amber)
        }
    }
}

@Composable
private fun LevelBar(label: String, level: Float, color: androidx.compose.ui.graphics.Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = VX.TextLo, fontSize = 12.sp, modifier = Modifier.padding(end = 10.dp).weight(0.28f))
        LinearProgressIndicator(
            progress = { (level * 4f).coerceIn(0f, 1f) },
            modifier = Modifier.weight(0.72f),
            color = color,
            trackColor = VX.Surface3,
        )
    }
}

@Composable
private fun Mono(text: String) {
    Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = VX.TextHi)
}
