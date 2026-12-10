package dev.voxshift.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import dev.voxshift.app.ui.ActivityScreen
import dev.voxshift.app.ui.SetupScreen
import dev.voxshift.app.ui.VX
import dev.voxshift.app.ui.VoiceScreen
import dev.voxshift.app.ui.VoxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VoxRuntime.init(applicationContext)
        enableEdgeToEdge()
        setContent { VoxTheme { VoxApp() } }
    }

    override fun onStop() {
        // Background microphone capture is restricted; the self-test is only meant for the open app.
        VoxRuntime.monitor.stop()
        super.onStop()
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Voice("Voice", Icons.Filled.PlayArrow),
    Setup("Setup", Icons.Filled.Settings),
    Activity("Activity", Icons.AutoMirrored.Filled.List),
}

@Composable
private fun VoxApp() {
    var tabIndex by rememberSaveable { mutableStateOf(0) }
    val tabs = Tab.values()
    Scaffold(
        containerColor = VX.Ink,
        bottomBar = {
            NavigationBar(containerColor = VX.Surface1) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tabIndex == i,
                        onClick = { tabIndex = i },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = VX.Ink,
                            selectedTextColor = VX.Cyan,
                            indicatorColor = VX.Cyan,
                            unselectedIconColor = VX.TextLo,
                            unselectedTextColor = VX.TextLo,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (tabs[tabIndex]) {
                Tab.Voice -> VoiceScreen()
                Tab.Setup -> SetupScreen()
                Tab.Activity -> ActivityScreen()
            }
        }
    }
}
