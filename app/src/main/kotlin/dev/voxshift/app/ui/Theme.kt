package dev.voxshift.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object VX {
    val Ink = Color(0xFF0A0A12)
    val Surface1 = Color(0xFF12121D)
    val Surface2 = Color(0xFF1B1B2A)
    val Surface3 = Color(0xFF26263A)
    val Outline = Color(0xFF2E2E45)
    val Violet = Color(0xFF8B5CF6)
    val Cyan = Color(0xFF22D3EE)
    val Mint = Color(0xFF34D399)
    val Amber = Color(0xFFFBBF24)
    val Rose = Color(0xFFFB7185)
    val TextHi = Color(0xFFF2F2F8)
    val TextLo = Color(0xFF9A9AB4)
}

@Composable
fun VoxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = VX.Violet,
            onPrimary = Color.White,
            secondary = VX.Cyan,
            onSecondary = VX.Ink,
            background = VX.Ink,
            onBackground = VX.TextHi,
            surface = VX.Surface1,
            onSurface = VX.TextHi,
            surfaceVariant = VX.Surface2,
            onSurfaceVariant = VX.TextLo,
            outline = VX.Outline,
            error = VX.Rose,
        ),
        content = content,
    )
}
