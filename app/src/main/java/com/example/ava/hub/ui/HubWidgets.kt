package com.example.ava.hub.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ava.hub.HubBattery
import com.example.ava.hub.HubGauges
import com.example.ava.hub.HubMedia
import com.example.ava.hub.HubNumbers
import com.example.ava.hub.HubState
import com.example.ava.hub.HubThing
import com.example.ava.hub.HubWeek
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.min

/** The size that the widgets are designed for, in points. They are drawn larger or smaller to fit. */
const val WIDGET_WIDTH = 344f
const val WIDGET_HEIGHT = 164f
const val WIDGET_RADIUS = 26f

internal val ringGreen = Color(0xFF36E452)
internal val ringAmber = Color(0xFFFF9F0A)
internal val ringRed = Color(0xFFEC253C)
internal val primary = Color.White.copy(alpha = 0.95f)
internal val secondary = Color.White.copy(alpha = 0.66f)
private val track = Color.White.copy(alpha = 0.1f)

class HubFonts(val text: FontFamily, val display: FontFamily)

val LocalHubFonts = staticCompositionLocalOf { HubFonts(FontFamily.Default, FontFamily.Default) }

/** What can be done on the home screen. */
interface HubActions {
    fun switch(thing: HubThing) {}
    fun shine(thing: HubThing, color: Int?, brightness: Int?) {}
    fun media(what: String) {}
    fun islandMedia(what: String) {}
    fun open(url: String) {}
    fun talk() {}
    fun stopRinging() {}
}

/** Draws in points of the design. */
private class Pen(
    val scope: DrawScope,
    val k: Float,
    private val measurer: TextMeasurer,
    private val fonts: HubFonts,
    private val isOutline: Boolean
) {
    enum class Align { START, CENTER, END }

    /** Text standing on a line. */
    fun text(
        text: String, x: Float, baseline: Float, size: Float, color: Color = primary,
        align: Align = Align.START, width: Float = 320f
    ) = with(scope) {
        if (text.isEmpty()) return@with
        val result = measurer.measure(
            text,
            TextStyle(
                fontFamily = if (size >= 17) fonts.display else fonts.text,
                fontWeight = FontWeight.Bold,
                fontSize = (size * k).toSp(),
                letterSpacing = (size * k * -0.012f).toSp()
            ),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = (width * k).toInt())
        )
        val left = when (align) {
            Align.START -> x * k
            Align.CENTER -> x * k - result.size.width / 2f
            Align.END -> x * k - result.size.width
        }
        drawText(result, color, Offset(left, baseline * k - result.firstBaseline))
    }

    fun ring(x: Float, y: Float, size: Float, share: Float, color: Color) = with(scope) {
        val line = size * (if (isOutline) 2.6f else 6f) / 63.3f * k
        val radius = size * k / 2 - line / 2
        val center = Offset(x * k, y * k)
        drawCircle(track, radius, center, style = Stroke(line))
        if (share > 0.002f) drawArc(
            color, -90f, 360 * share.coerceAtMost(1f), false,
            center - Offset(radius, radius), Size(radius * 2, radius * 2),
            style = Stroke(line, cap = StrokeCap.Round)
        )
    }

    fun art(name: String, x: Float, y: Float, size: Float) =
        scope.drawArt(name, Offset(x * k, y * k), size * k)

    fun title(title: String, note: String = "", noteColor: Color = secondary, dot: Color? = null) {
        if (dot != null) scope.drawCircle(dot, 4 * k, Offset(22 * k, 20 * k))
        text(title, if (dot != null) 33f else 18f, 24.7f, 13f, width = 170f)
        text(note, WIDGET_WIDTH - 18, 24.7f, 13f, noteColor, Align.END, 180f)
    }

    /** Seven days as bars, the last one is today. */
    fun week(
        left: Float, top: Float, width: Float, height: Float, bar: Float, font: Float,
        days: List<Float>, letters: List<String>, least: Float
    ) = with(scope) {
        val full = height - font * 1.25f - 6
        val most = max(days.maxOrNull() ?: 0f, least)
        val step = width / 7
        for (i in 0 until 7) {
            val today = i == 6
            val h = max(min(6f, bar), full * (days.getOrNull(i) ?: 0f) / most)
            val x = left + step * (i + 0.5f)
            drawRoundRect(
                if (today) ringGreen else Color.White.copy(alpha = if (isOutline) 0.5f else 0.2f),
                Offset((x - bar / 2) * k, (top + full - h) * k), Size(bar * k, h * k),
                CornerRadius(min(6f, bar / 2) * k), if (isOutline) Stroke(1.2f * k) else Fill
            )
            text(
                letters.getOrElse(i) { "" }, x, top + height - 2.5f, font,
                Color.White.copy(alpha = if (today) 0.85f else 0.56f), Align.CENTER
            )
        }
    }
}

@Composable
private fun Drawn(draw: Pen.() -> Unit) {
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val fonts = LocalHubFonts.current
    val isOutline = LocalIsOutline.current
    Canvas(Modifier.fillMaxSize()) { Pen(this, size.width / WIDGET_WIDTH, measurer, fonts, isOutline).draw() }
}

@Composable
private fun animated(value: Float): State<Float> =
    animateFloatAsState(value, spring(dampingRatio = 1f, stiffness = 120f))

/** One widget without its glass. [letters] are the first letters of the last seven days. */
@Composable
fun HubWidget(
    kind: String,
    state: State<HubState>,
    letters: List<String>,
    cover: ImageBitmap?,
    actions: HubActions,
    onMore: (HubThing) -> Unit
) {
    // so that news for one widget don't touch the others
    @Composable
    fun <T> part(what: HubState.() -> T) = remember(kind) { derivedStateOf { state.value.what() } }.value
    when (part { typeOf(kind) }) {
        WidgetType.BATTERIES -> BatteriesWidget(part { batteries })
        WidgetType.HOME -> HomeWidget(part { things }, actions, onMore)
        WidgetType.MEDIA -> MediaWidget(part { media }, cover, actions)
        WidgetType.GAUGES -> part { gauges[kind] }?.let { GaugesWidget(it) }
        WidgetType.NUMBERS -> part { numbers[kind] }?.let { NumbersWidget(it, letters, actions) }
        WidgetType.WEEK -> part { weeks[kind] }?.let { WeekWidget(it, letters) }
        null -> Unit
    }
}

private enum class WidgetType { BATTERIES, HOME, MEDIA, GAUGES, NUMBERS, WEEK }

private fun HubState.typeOf(kind: String) = when (kind) {
    "batteries" -> WidgetType.BATTERIES
    "home" -> WidgetType.HOME
    "media" -> WidgetType.MEDIA
    in gauges -> WidgetType.GAUGES
    in numbers -> WidgetType.NUMBERS
    in weeks -> WidgetType.WEEK
    else -> null
}

private fun column(i: Int, count: Int = 4) =
    WIDGET_WIDTH / 2 + (i - (count - 1) / 2f) * if (count == 3) 100f else 80.5f

@Composable
private fun BatteriesWidget(batteries: List<HubBattery>) {
    val shown = batteries.take(4)
    if (shown.isEmpty()) return Message("Batteries", "The batteries of your devices show up here.")
    val shares = shown.map { animated(max(1, it.level) / 100f) }
    Drawn {
        val size = if (shown.size == 3) 68f else 63.3f
        shown.forEachIndexed { i, it ->
            val x = column(i, shown.size)
            val fade = if (it.isOld) 0.55f else 1f
            val color = if (it.level < 25 && !it.isCharging) ringRed else ringGreen
            ring(x, 60f, size, shares[i].value, color.copy(alpha = fade))
            art(it.art, x, 60f, 46f)
            if (it.isCharging) art("bolt", x, 60f - size / 2 + 2.5f, 15f)
            text("${it.level}%", x, 121f, 17f, primary.copy(alpha = 0.95f * fade), Pen.Align.CENTER)
            text(it.name, x, 138f, 12f, secondary, Pen.Align.CENTER, 78f)
        }
    }
}

@Composable
private fun GaugesWidget(gauges: HubGauges) {
    val shares = gauges.rings.take(4).map { animated(it.share) }
    Drawn {
        title(gauges.title, gauges.note)
        shares.forEachIndexed { i, share ->
            val ring = gauges.rings[i]
            val color = if (ring.share >= 0.9f) ringRed else if (ring.share >= 0.75f) ringAmber else ringGreen
            ring(column(i), 66.5f, 63.3f, share.value, color)
            art(ring.art, column(i), 66.5f, 30f)
            text(ring.text, column(i), 128f, 17f, align = Pen.Align.CENTER, width = 80f)
        }
    }
}

@Composable
private fun NumbersWidget(numbers: HubNumbers, letters: List<String>, actions: HubActions) {
    Drawn {
        val warning = listOf(secondary, ringAmber, ringRed)[numbers.noteLevel.coerceIn(0, 2)]
        title(
            numbers.title, numbers.note, warning,
            numbers.isUp?.let { if (it) ringGreen else ringRed }
        )
        for (i in 0 until min(4, numbers.values.size)) {
            val x = if (i % 2 == 0) 18f else 132f
            val y = if (i < 2) 63f else 118f
            val color = if (numbers.urgent.getOrElse(i) { false }) ringAmber else primary
            text(numbers.values[i], x, y, 20f, color, width = if (i % 2 == 0) 112f else 84f)
            text(numbers.labels.getOrElse(i) { "" }, x, y + 18, 12f, secondary, width = if (i % 2 == 0) 112f else 90f)
        }
        week(221f, 45f, 108f, 106f, 9.4f, 11f, numbers.week, letters, 1f)
    }
    if (numbers.url.isNotEmpty())
        Box(Modifier.fillMaxSize().tap(numbers.title) { actions.open(numbers.url) })
}

@Composable
private fun WeekWidget(week: HubWeek, letters: List<String>) = Drawn {
    title(week.title, week.note)
    week(18f, 42f, WIDGET_WIDTH - 36, 109f, 20f, 12f, week.days, letters, week.least)
}

@Composable
private fun Message(title: String, text: String) = Drawn {
    title(title)
    text(text, 18f, 88f, 14f, primary, width = WIDGET_WIDTH - 36)
}

private val lampFill = Brush.verticalGradient(listOf(Color(0xFFF5B13D), Color(0xFFF09A1A)))
private val plugFill = Brush.verticalGradient(listOf(Color(0xFF4A9CF5), Color(0xFF2380F0)))
private val offFill = Brush.verticalGradient(listOf(track, track))
private val edgeLight = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.42f), 0.12f to Color.White.copy(alpha = 0.07f),
    0.88f to Color.White.copy(alpha = 0.07f), 1f to Color.White.copy(alpha = 0.26f)
)

internal fun rgb(color: Int) = Color(color or (0xFF shl 24))

/** How pure a colour is, from white to a full colour. */
internal fun Color.purity(): Float {
    val most = maxOf(red, green, blue)
    return if (most <= 0) 0f else (most - minOf(red, green, blue)) / most
}

private fun Color.lightness() = 0.299f * red + 0.587f * green + 0.114f * blue

@Composable
private fun HomeWidget(things: List<HubThing>, actions: HubActions, onMore: (HubThing) -> Unit) {
    val shown = things.take(4)
    if (shown.isEmpty()) return Message("Home", "Your lights and plugs show up here.")
    Drawn {
        val on = shown.count { it.isOn && !it.isGone }
        title("Home", if (on == 0) "All off" else "$on on")
        shown.forEachIndexed { i, it ->
            text(
                if (it.hasMore) "${it.name} ›" else it.name, column(i, shown.size), 130f, 12f,
                if (it.isOn) primary else secondary, Pen.Align.CENTER, 78f
            )
        }
    }
    shown.forEachIndexed { i, it ->
        At(column(i, shown.size), 77f, 62f) {
            ThingTile(it, if (it.hasMore) ({ onMore(it) }) else null) { actions.switch(it) }
        }
        if (it.hasMore) At(column(i, shown.size), 129f, 78f, 34f) {
            Box(Modifier.fillMaxSize().tap("${it.name}, colour") { onMore(it) })
        }
    }
}

/** Places something by its middle, in points of the design. */
@Composable
private fun At(x: Float, y: Float, width: Float, height: Float = width, content: @Composable () -> Unit) {
    val k = LocalPoint.current
    Box(Modifier.offset(k * (x - width / 2), k * (y - height / 2)).size(k * width, k * height)) { content() }
}

/** How large one point of the widget design is on this screen. */
val LocalPoint = staticCompositionLocalOf { 1.dp }

/** Lit in the light's own colour or amber (lamps), or blue (plugs) while it is on. */
@Composable
fun ThingTile(thing: HubThing, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val lit = thing.isOn && !thing.isGone
    val color = thing.color?.let(::rgb)?.takeIf { it.purity() >= 0.16f }
    val pale = lit && color != null && color.lightness() > 0.72f
    val fill = when {
        !lit -> offFill
        !thing.isLamp -> plugFill
        color == null -> lampFill
        else -> Brush.verticalGradient(
            listOf(lerp(color, Color.Black, 0.04f), lerp(color, Color.Black, 0.2f))
        )
    }
    val isOutline = LocalIsOutline.current
    val haptics = LocalHapticFeedback.current
    val ink = if (isOutline) Color.White.copy(alpha = if (lit) 1f else 0.55f)
    else if (pale) Color.Black.copy(alpha = 0.72f) else Color.White.copy(alpha = if (lit) 1f else 0.8f)
    Box(
        Modifier
            .fillMaxSize()
            .press(thing.name, enabled = !thing.isGone, onLong = onLong) {
                haptics.performHapticFeedback(if (thing.isOn) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                onClick()
            }
            .graphicsLayer { alpha = if (thing.isGone) 0.45f else 1f }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val outline = smoothCorners(size, size.width * ICON_RADIUS)
            if (isOutline) {
                val edge = if (!lit) Color.White.copy(alpha = 0.35f)
                else if (!thing.isLamp) Color(0xFF4A9CF5) else color ?: Color(0xFFF5B13D)
                drawPath(outline, edge, style = Stroke((if (lit) 1.8f else 1.2f).dp.toPx()))
                drawArt(thing.art, center, size.width * 0.62f, if (lit) edge else ink, Color.Transparent, Color.Black, 1.3f)
                return@Canvas
            }
            drawPath(outline, fill)
            clipPath(outline) { drawPath(outline, edgeLight, style = Stroke(1.5.dp.toPx())) }
            drawArt(
                thing.art, center, size.width * 0.62f, ink,
                if (!lit) Color.White.copy(alpha = 0.12f) else ink.copy(alpha = if (pale) 0.6f else 0.9f),
                if (!lit) Color.Black.copy(alpha = 0.5f)
                else if (pale) Color.White.copy(alpha = 0.95f)
                else lerp(color ?: Color(0xFFF09A1A), Color.Black, 0.12f),
                1.6f
            )
            if (thing.hasMore) {
                // a quiet dot in the light's own colour, inside the corner
                val at = Offset(size.width - size.width * 0.177f, size.height - size.height * 0.177f)
                val dot = thing.color?.let(::rgb) ?: Color(0xFFFFD9A0)
                drawCircle(dot, size.width * 0.09f, at)
                drawCircle(Color.White, size.width * 0.09f, at, style = Stroke(size.width * 0.032f))
            }
        }
    }
}

@Composable
private fun MediaWidget(media: HubMedia?, cover: ImageBitmap?, actions: HubActions) {
    if (media == null || media.title.isEmpty()) return Message("Now playing", "Nothing is playing.")
    Drawn {
        title("Now playing", media.app)
        val side = 96 * k
        val outline = smoothCorners(Size(side, side), 16 * k)
        scope.translate(18 * k, 46 * k) {
            drawPath(outline, track)
            if (cover != null) clipPath(outline) {
                drawImage(cover, dstOffset = IntOffset.Zero, dstSize = IntSize(side.toInt() + 1, side.toInt() + 1))
            } else drawArt("note", Offset(side / 2, side / 2), 40 * k, Color.White.copy(alpha = 0.5f))
        }
        text(media.title, 130f, 66f, 17f, width = WIDGET_WIDTH - 148)
        text(media.artist, 130f, 86f, 14f, secondary, width = WIDGET_WIDTH - 148)
    }
    At(140f, 121f, 40f) { MediaButton("previous", 21f, actions) }
    At(186f, 121f, 40f) { MediaButton(if (media.isPlaying) "pause" else "play", 25f, actions) }
    At(232f, 121f, 40f) { MediaButton("next", 21f, actions) }
}

@Composable
private fun MediaButton(name: String, size: Float, actions: HubActions) {
    val k = LocalPoint.current
    Box(Modifier.fillMaxSize().press(name) { actions.media(name) }, Alignment.Center) {
        Canvas(Modifier.size(k * size)) { drawArt(name, center, this.size.width, primary) }
    }
}

/** A finger that only scrolls shouldn't press anything on its way. In milliseconds. */
private const val PRESSED_AFTER = 45L
private const val PRESSED_AT_LEAST = 60L

/** A button that gives way under the finger and springs back. */
@Composable
internal fun Modifier.press(
    label: String,
    enabled: Boolean = true,
    onLong: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val scale = remember { Animatable(1f) }
    val click by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLong)
    return this
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .semantics {
            contentDescription = label
            onClick { click(); true }
        }
        .then(
            if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        var isDown = false
                        val sinks = scope.launch {
                            delay(PRESSED_AFTER)
                            isDown = true
                            scale.animateTo(0.9f, swing(0.18f, 0.9f))
                        }
                        val isClicked = tryAwaitRelease()
                        sinks.cancel()
                        scope.launch {
                            if (isClicked && !isDown) withTimeoutOrNull(PRESSED_AT_LEAST) { scale.animateTo(0.92f, swing(0.1f)) }
                            scale.animateTo(1f, swing(0.3f, 0.55f))
                        }
                    },
                    onLongPress = long?.let {
                        { _ ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            long?.invoke()
                        }
                    },
                    onTap = { click() }
                )
            }
        )
}

@Composable
internal fun Modifier.tap(label: String, onClick: () -> Unit): Modifier {
    val click by rememberUpdatedState(onClick)
    return this
        .semantics {
            contentDescription = label
            onClick { click(); true }
        }
        .pointerInput(Unit) { detectTapGestures { click() } }
}

@Composable
internal fun Glass(glass: ImageBitmap?, width: Dp, height: Dp, radius: Float, content: @Composable () -> Unit) {
    Box(Modifier.size(width, height)) {
        if (glass != null) Canvas(Modifier.fillMaxSize()) { drawImage(glass) }
        else Box(Modifier.fillMaxSize().background(Color(0x66808790), SmoothShape(radius)))
        content()
    }
}
