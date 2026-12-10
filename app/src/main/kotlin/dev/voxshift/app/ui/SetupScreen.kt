package dev.voxshift.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.voxshift.app.VoxRuntime
import dev.voxshift.app.root.Check
import dev.voxshift.app.root.Diagnostics
import dev.voxshift.app.root.Level
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun SetupScreen() {
    val scope = rememberCoroutineScope()
    val hub by VoxRuntime.hub.state.collectAsStateWithLifecycle()
    var checks by remember { mutableStateOf<List<Check>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Gap(8.dp)
        Text("Setup", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(
            "VoxShift needs LSPosed to reach inside other apps. Everything it does lives in memory and " +
                "disappears on reboot.",
            color = VX.TextLo,
        )

        SectionTitle("Environment checks")
        VxCard {
            Text(
                "Uses root only to read state. The commands it runs are listed on the Activity tab.",
                color = VX.TextLo, fontSize = 13.sp,
            )
            Button(
                enabled = !busy,
                onClick = {
                    busy = true
                    val running = hub.running
                    val seen = hub.everConnected
                    scope.launch(Dispatchers.IO) {
                        checks = Diagnostics.run(running, seen)
                        busy = false
                    }
                },
            ) { Text(if (busy) "Checking…" else "Run checks") }
            checks.forEach { CheckRow(it) }
        }

        SectionTitle("Hook it into an app")
        VxCard {
            Step(1, "Root and modules", "Get root the way you normally do, then make sure Zygisk Next and LSPosed are loaded. In a temporary-root setup, re-run your exploit after every reboot.")
            Step(2, "Enable the module", "In the LSPosed manager open Modules, switch VoxShift on, and tick only the apps whose voice you want changed.")
            Step(3, "Start VoxShift", "Press the power button on the Voice tab. The bridge listens on 127.0.0.1 only.")
            Step(4, "Restart the app", "Force-stop the ticked app and open it again so LSPosed loads the hook.")
            Step(5, "Check", "Start a call or recording in that app. It should appear on the Activity tab.")
        }

        SectionTitle("What to expect")
        VxCard {
            Text("Works with apps that record through Android's Java AudioRecord (most WebRTC-based call and chat apps).", fontSize = 14.sp)
            Text("Does not reach apps that capture with native AAudio / OpenSL ES, or that record through MediaRecorder. Many games and some call apps do that.", fontSize = 14.sp, color = VX.Amber)
            Text("Apps that detect root or injection may refuse to run. Only tick apps you are willing to test with.", fontSize = 14.sp, color = VX.TextLo)
        }

        SectionTitle("What VoxShift never does")
        VxCard {
            Text("• Never remounts, writes to or modifies /system, /vendor, /product or the boot image.", fontSize = 14.sp)
            Text("• Never changes SELinux, verity or verified-boot state.", fontSize = 14.sp)
            Text("• Only runs the fixed list of read-only root commands shown on the Activity tab.", fontSize = 14.sp)
            Text("• Keeps its own files in its private app storage; uninstalling removes them.", fontSize = 14.sp)
        }
        Gap(24.dp)
    }
}

@Composable
private fun CheckRow(c: Check) {
    val color = when (c.level) {
        Level.OK -> VX.Mint
        Level.WARN -> VX.Amber
        Level.FAIL -> VX.Rose
        Level.INFO -> VX.Cyan
    }
    val tag = when (c.level) {
        Level.OK -> "OK"
        Level.WARN -> "CHECK"
        Level.FAIL -> "FIX"
        Level.INFO -> "INFO"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Pill(tag, color, Modifier.padding(top = 2.dp))
        Column(Modifier.weight(1f)) {
            Text(c.title, fontWeight = FontWeight.Medium)
            Text(c.detail, color = VX.TextLo, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Step(n: Int, title: String, body: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Pill("$n", VX.Violet)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(body, color = VX.TextLo, fontSize = 13.sp)
        }
    }
}
