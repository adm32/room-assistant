package com.example.ava.hub.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ava.hub.AssistantPhase
import com.example.ava.hub.AssistantPhase.HIDDEN
import com.example.ava.hub.AssistantPhase.LISTENING
import com.example.ava.hub.AssistantPhase.PROBLEM
import com.example.ava.hub.AssistantPhase.SPEAKING
import com.example.ava.hub.AssistantPhase.THINKING
import com.example.ava.hub.AssistantView
import kotlin.math.exp
import kotlin.math.sin

// the light without LED strips
private val LEFT = Color(0xFF3D8BFF)
private val RIGHT = Color(0xFFFF6A3D)

private val AssistantPhase.isAnswer get() = this == SPEAKING || this == PROBLEM

/**
 * A drop of dark glass that comes out of the camera while somebody talks to the assistant. It shows
 * the voice as light, then it is a pill with circling dots, and then it opens and shows the answer.
 *
 * [level] is how loud the voice is right now, from 0 to 1, and [camera] where the camera is. The
 * glass bends the [content]. Without any, for example over other apps, it is only see-through. If
 * there is an island around the camera, [rest] is its size and the drop begins and ends as it. The
 * light has the [colors] of this moment from left to right, or stays as it is if there are none.
 */
@Composable
fun AssistantDrop(
    view: AssistantView, level: () -> Float, modifier: Modifier = Modifier,
    camera: DpOffset? = null, rest: DpSize? = null, colors: () -> List<Color> = { emptyList() },
    content: (@Composable () -> Unit)? = null
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val phase = view.phase
    // the words stay while it closes
    var last by remember { mutableStateOf(view) }
    if (phase != HIDDEN && last != view) last = view
    var words by remember { mutableStateOf(0.dp) }
    val hole = camera ?: DpOffset(maxWidth / 2, 20.dp)

    val width by drop(
        when (phase) {
            HIDDEN -> rest?.let { it.width / 2 } ?: 13.dp
            LISTENING -> 78.dp
            THINKING -> 120.dp
            else -> maxWidth / 2 - 12.dp
        }, phase == HIDDEN
    )
    val height by drop(
        when (phase) {
            HIDDEN -> rest?.let { it.height / 2 } ?: 13.dp
            LISTENING -> 58.dp
            THINKING -> 30.dp
            else -> (words / 2).coerceAtLeast(52.dp)
        }, phase == HIDDEN
    )
    val top by drop(
        when (phase) {
            HIDDEN -> if (rest != null) islandTop(camera) else hole.y - 13.dp
            LISTENING -> 5.dp
            else -> 9.dp
        }, phase == HIDDEN
    )
    val x by drop(if (phase == HIDDEN && rest == null) hole.x else maxWidth / 2, phase == HIDDEN)
    val corner by drop(if (phase.isAnswer) 44.dp else if (phase == LISTENING) 57.dp else 30.dp, true)
    val open by animateFloatAsState(if (phase.isAnswer) 1f else 0f, spring(1f, 300f))
    val oval by animateFloatAsState(if (phase == LISTENING) 1f else 0f, spring(1f, 420f))
    val glass by animateFloatAsState(if (phase == LISTENING) 1f else 0f, tween(if (phase == LISTENING) 420 else 160))
    val wave by animateFloatAsState(
        if (phase == LISTENING) 1f else 0f, if (phase == LISTENING) tween(420, 130) else tween(130)
    )
    val dots by animateFloatAsState(
        if (phase == THINKING) 1f else 0f, if (phase == THINKING) tween(90, 50) else tween(160)
    )
    val toSide by animateFloatAsState(if (phase == THINKING) 1f else 0f, spring(0.86f, 170f))
    val spread by animateFloatAsState(
        if (phase == THINKING) 1f else 0f, if (phase == THINKING) tween(420, 300, FastOutSlowInEasing) else tween(200)
    )
    val text by animateFloatAsState(
        if (phase.isAnswer) 1f else 0f, if (phase.isAnswer) tween(320, 150) else tween(70)
    )
    val problem by animateFloatAsState(if (phase == PROBLEM) 1f else 0f)
    val shown by animateFloatAsState(
        if (phase == HIDDEN) 0f else 1f, if (phase == HIDDEN) tween(130, 260) else tween(50)
    )

    var time by remember { mutableFloatStateOf(0f) }
    var loud by remember { mutableFloatStateOf(0f) }
    var left by remember { mutableStateOf(LEFT) }
    var right by remember { mutableStateOf(RIGHT) }
    val isVisible = phase != HIDDEN || shown > 0f
    LaunchedEffect(isVisible) {
        var before = 0L
        while (isVisible) withFrameNanos { now ->
            val passed = if (before == 0L) 0f else ((now - before) / 1e9f).coerceAtMost(0.1f)
            before = now
            time += passed
            val target = level().coerceIn(0f, 1f)
            // up quickly, down slowly, like a needle
            loud += (target - loud) * (1 - exp(-passed * if (target > loud) 20f else 7f))
            val now = colors()
            val change = if (passed == 0f) 1f else 1 - exp(-passed * 7f)
            left = lerp(left, now.firstOrNull() ?: left, change)
            right = lerp(right, now.lastOrNull() ?: right, change)
        }
    }

    val maker = LocalLightMaker.current
    val program = remember(maker, content == null) { maker(if (content == null) DROP_ALONE else DROP_OVER_CONTENT) }
    val density = LocalDensity.current.density
    /** Tells the program everything about this moment. */
    fun LightProgram.at(size: Size) = apply {
        // it breathes a little while it listens, and grows with the voice
        val more = oval * (1.6f * sin(time * 2.4f) + 6f * loud)
        val w = width.value + more
        val h = height.value + more * 0.7f
        set("size", size.width, size.height)
        set("middle", x.value * density, (top.value + h) * density)
        set("dp", density)
        set("time", time)
        set("shown", shown)
        set("reach", w, h)
        set("corner", corner.value.coerceAtMost(minOf(w, h)))
        set("oval", oval)
        // how much of it is clear glass at the bottom
        val rest = 2 * h * (0.14f + 0.46f * glass)
        set("black", 2 * h - rest - (30f - rest) * open)
        set("clear", 30f + 14f * glass + 10f * open)
        set("wave", wave)
        set("loud", loud)
        set("waveAt", h * 0.10f)
        set("dots", dots)
        set("dotsAt", -(w - 32f) * toSide, h * 0.10f * (1 - toSide))
        set("spread", spread)
        set("problem", problem)
        set("left", left.red, left.green, left.blue)
        set("right", right.red, right.green, right.blue)
    }

    if (content != null) Box(
        Modifier.fillMaxSize().graphicsLayer {
            renderEffect = if (isVisible) program?.at(size)?.effect() else null
        }
    ) { content() }
    if (!isVisible) return@BoxWithConstraints
    if (content == null || program == null) Canvas(Modifier.fillMaxSize()) {
        if (program != null) return@Canvas drawRect(program.at(size).brush())
        // for devices that can't run the program
        val h = Size(width.toPx(), height.toPx())
        val at = Offset(x.toPx() - h.width, top.toPx())
        drawRoundRect(
            Color(0xFF08080A), at, h * 2f, CornerRadius(corner.toPx().coerceAtMost(h.minDimension)), alpha = shown
        )
        val light = Size(h.width * 1.7f, (4 + 30 * loud).dp.toPx())
        drawOval(
            Brush.horizontalGradient(
                listOf(left, lerp(left, right, 0.5f), right),
                x.toPx() - light.width / 2, x.toPx() + light.width / 2
            ), Offset(x.toPx() - light.width / 2, at.y + h.height * 1.1f - light.height / 2), light, alpha = wave
        )
        drawCircle(Color.White, 6.dp.toPx(), Offset(x.toPx() - h.width + 32.dp.toPx(), at.y + h.height), alpha = dots)
    }
    if (last.phase.isAnswer) Words(last, { text }, 9.dp) { words = it }
}

@Composable
private fun drop(target: Dp, closes: Boolean) =
    animateDpAsState(target, if (closes) spring(1f, 520f) else spring(0.76f, 330f))

/** What was understood and the answer. */
@Composable
private fun Words(view: AssistantView, strength: () -> Float, top: Dp, onHeight: (Dp) -> Unit) {
    val density = LocalDensity.current
    Column(
        Modifier
            .graphicsLayer {
                alpha = strength()
                translationY = (1 - strength()) * -10.dp.toPx()
            }
            .padding(start = 12.dp, end = 12.dp, top = top)
            .fillMaxWidth()
            .onSizeChanged { onHeight(with(density) { it.height.toDp() }) }
            .padding(start = 26.dp, end = 26.dp, top = 42.dp, bottom = 44.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (view.heard.isNotEmpty()) Line(view.heard, 15, Color.White.copy(alpha = 0.55f), 2)
        if (view.answer.isNotEmpty())
            Line(view.answer, if (view.answer.length > 160) 18 else 21, Color.White, 14)
    }
}

@Composable
private fun Line(text: String, size: Int, color: Color, lines: Int) = BasicText(
    text,
    style = TextStyle(
        color = color, fontFamily = LocalHubFonts.current.display, fontWeight = FontWeight.Bold,
        fontSize = size.sp, lineHeight = (size * 1.28f).sp
    ),
    maxLines = lines, overflow = TextOverflow.Ellipsis
)
