package dev.voxshift.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun VxCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val border = if (selected) BorderStroke(1.5.dp, VX.Violet) else BorderStroke(1.dp, VX.Outline)
    val base = modifier.fillMaxWidth()
    val m = if (onClick != null) base.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick) else base
    Surface(
        modifier = m,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) VX.Surface2 else VX.Surface1,
        border = border,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        color = VX.TextLo,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.4.sp,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp),
    )
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, color = VX.TextLo, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontWeight = FontWeight.Medium)
            Text(valueText, color = VX.Cyan, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = VX.Cyan,
                activeTrackColor = VX.Violet,
                inactiveTrackColor = VX.Surface3,
            ),
        )
    }
}

/** The big power button. Pulses while running and swells with the converted voice level. */
@Composable
fun PowerOrb(running: Boolean, level: Float, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val infinite = rememberInfiniteTransition(label = "orb")
    val pulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse",
    )
    val swell by animateFloatAsState(
        targetValue = (level * 5f).coerceIn(0f, 1f),
        animationSpec = tween(120),
        label = "swell",
    )
    Box(
        modifier
            .size(240.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = size.minDimension / 2f
            val core = r * 0.56f
            if (running) {
                for (i in 0..2) {
                    val t = (pulse + i / 3f) % 1f
                    drawCircle(
                        color = VX.Cyan.copy(alpha = (1f - t) * 0.28f),
                        radius = core + (r - core) * t,
                        style = Stroke(width = 3f),
                    )
                }
                val glow = core * (1.45f + 0.35f * swell)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(VX.Violet.copy(alpha = 0.40f + 0.30f * swell), Color.Transparent),
                        center = c,
                        radius = glow,
                    ),
                    radius = glow,
                    center = c,
                )
            }
            drawCircle(
                brush = Brush.linearGradient(
                    colors = if (running) listOf(VX.Violet, VX.Cyan) else listOf(VX.Surface2, VX.Surface3),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height),
                ),
                radius = core,
                center = c,
            )
            // power glyph: open ring with a bar
            val g = core * 0.46f
            val stroke = core * 0.09f
            drawArc(
                color = if (running) Color.White else VX.TextLo,
                startAngle = -60f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = Offset(c.x - g, c.y - g),
                size = Size(g * 2, g * 2),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawLine(
                color = if (running) Color.White else VX.TextLo,
                start = Offset(c.x, c.y - g * 1.15f),
                end = Offset(c.x, c.y - g * 0.1f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
fun Gap(h: Dp = 8.dp) = Spacer(Modifier.height(h))

@Composable
fun muted(): Color = MaterialTheme.colorScheme.onSurfaceVariant
