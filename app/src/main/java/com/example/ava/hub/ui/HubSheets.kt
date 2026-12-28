package com.example.ava.hub.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ava.hub.HubThing
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

@Composable
internal fun Words(
    text: String, size: Float, modifier: Modifier = Modifier, color: Color = Color.White,
    align: TextAlign = TextAlign.Start, lines: Int = 1, style: TextStyle = TextStyle.Default
) = BasicText(
    text, modifier,
    style = style.copy(
        color = color, fontSize = size.sp, fontWeight = FontWeight.Bold, textAlign = align,
        fontFamily = LocalHubFonts.current.let { if (size >= 17) it.display else it.text },
        letterSpacing = (size * -0.012f).sp
    ),
    maxLines = lines, overflow = TextOverflow.Ellipsis
)

/** A sheet of liquid glass from the bottom, closed by a tap beside it or by pulling it down. */
@Composable
internal fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val close by rememberUpdatedState(onClose)
    val rise = rememberRise()
    var pulled by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.26f))
            .pointerInput(Unit) { detectTapGestures { close() } }
    ) {
        LiquidGlass(
            corner = 40.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset { IntOffset(0, ((1 - rise.value) * 90.dp.toPx() + pulled).toInt()) }
                .padding(10.dp)
                .fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures { } }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = { if (pulled > 60.dp.toPx()) close() else pulled = 0f },
                        onDragCancel = { pulled = 0f }
                    ) { _, by -> pulled = (pulled + by).coerceAtLeast(0f) }
                }
        ) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content
            )
        }
    }
}

private class Scene(val name: String, val color: Int, val brightness: Int)

private val scenes = listOf(
    Scene("Relax", 0xFF8A3C, 45), Scene("Focus", 0xFFF1E0, 100), Scene("Movie", 0x3B22FF, 18),
    Scene("Gaming", 0x8C00FF, 80), Scene("Night", 0xFF2A00, 5)
)

/** The colour and brightness of a light. */
@Composable
fun LightSheet(thing: HubThing, actions: HubActions, onClose: () -> Unit) = Sheet(onClose) {
    // what the finger chose counts until the sheet closes, the lamp answers later
    var color by remember { mutableStateOf(thing.color) }
    var bright by remember { mutableFloatStateOf((thing.brightness ?: 100) / 100f) }
    fun send() = actions.shine(
        thing, color, if (thing.brightness == null) null else (bright * 100).toInt().coerceAtLeast(1)
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words(thing.name, 22f)
            Spacer(Modifier.height(3.dp))
            Words(if (thing.isOn) "${(bright * 100).toInt()} %" else "Off", 14f, color = secondary)
        }
        Box(Modifier.size(56.dp)) { ThingTile(thing.copy(color = color)) { actions.switch(thing) } }
    }
    Spacer(Modifier.height(20.dp))
    if (color != null) {
        ColorWheel(rgb(color!!), Modifier.size(236.dp)) {
            color = it.toArgb() and 0xFFFFFF
            send()
        }
        Spacer(Modifier.height(22.dp))
    }
    if (thing.brightness != null) {
        BrightBar(bright, color?.let(::rgb) ?: Color(0xFFFFC37A)) {
            bright = it
            send()
        }
        Spacer(Modifier.height(20.dp))
    }
    if (color != null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for (scene in scenes) Column(
            Modifier.width(58.dp).press(scene.name) {
                color = scene.color
                bright = scene.brightness / 100f
                send()
            },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Canvas(Modifier.size(42.dp)) {
                val own = rgb(scene.color)
                drawCircle(Brush.verticalGradient(listOf(lerp(own, Color.White, 0.22f), own)))
                drawCircle(Color.White.copy(alpha = 0.3f), style = Stroke(1.dp.toPx()))
            }
            Spacer(Modifier.height(6.dp))
            Words(scene.name, 12f, color = secondary, align = TextAlign.Center)
        }
    }
}

// A wide soft middle, so that pastel shades are easy to hit
private const val WHEEL_POWER = 1.25f

private fun colorOf(hue: Float, purity: Float) = Color.hsv(((hue % 1 + 1) % 1) * 360, purity, 1f)

/** All colours on a disc: the hue goes round, white is in the middle. */
@Composable
private fun ColorWheel(color: Color, modifier: Modifier, onChange: (Color) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val hue = remember { (0..36).map { colorOf(it / 36f, 1f) } }
    Canvas(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                fun pick(at: Offset) {
                    val x = at.x - size.width / 2f
                    val y = at.y - size.height / 2f
                    val far = min(1f, Offset(x, y).getDistance() / (size.width / 2f)).pow(WHEEL_POWER)
                    change(colorOf(atan2(y, x) / (2 * PI.toFloat()), far))
                }

                val down = awaitFirstDown()
                down.consume()
                pick(down.position)
                drag(down.id) {
                    it.consume()
                    pick(it.position)
                }
            }
        }
    ) {
        val radius = size.width / 2
        drawCircle(Brush.sweepGradient(hue))
        drawCircle(
            Brush.radialGradient(
                *(0..10).map { it / 10f to Color.White.copy(alpha = 1 - (it / 10f).pow(WHEEL_POWER)) }.toTypedArray()
            )
        )
        drawCircle(Color.White.copy(alpha = 0.35f), style = Stroke(1.5.dp.toPx()))
        val most = maxOf(color.red, color.green, color.blue)
        val least = minOf(color.red, color.green, color.blue)
        val spread = most - least
        val angle = if (spread <= 0) 0f else (when (most) {
            color.red -> (color.green - color.blue) / spread
            color.green -> 2 + (color.blue - color.red) / spread
            else -> 4 + (color.red - color.green) / spread
        }) / 6 * 2 * PI.toFloat()
        val thumb = 17.dp.toPx()
        val far = min(color.purity().pow(1 / WHEEL_POWER) * radius, radius - thumb * 0.72f)
        val at = center + Offset(cos(angle) * far, sin(angle) * far)
        drawCircle(Color.Black.copy(alpha = 0.16f), thumb + 1.5.dp.toPx(), at + Offset(0f, 1.5.dp.toPx()))
        drawCircle(Color.White, thumb, at)
        drawCircle(color, thumb - 3.5.dp.toPx(), at)
    }
}

/** A thick bar that fills up with the light's colour. */
@Composable
private fun BrightBar(value: Float, color: Color, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    Canvas(
        Modifier.fillMaxWidth().height(56.dp).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                change((down.position.x / size.width).coerceIn(0.01f, 1f))
                drag(down.id) {
                    it.consume()
                    change((it.position.x / size.width).coerceIn(0.01f, 1f))
                }
            }
        }
    ) {
        val outline = smoothCorners(size, 20.dp.toPx())
        clipPath(outline) {
            drawRect(Color.White.copy(alpha = 0.12f))
            drawRect(
                Brush.verticalGradient(listOf(lerp(color, Color.White, 0.25f), color)),
                size = Size(size.width * value, size.height)
            )
        }
        drawArt("sun", Offset(30.dp.toPx(), size.height / 2), 26.dp.toPx(), Color.Black.copy(alpha = 0.55f), line = 1.9f)
    }
}
