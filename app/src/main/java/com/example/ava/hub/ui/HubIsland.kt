package com.example.ava.hub.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ava.hub.HubMedia
import com.example.ava.hub.Island
import com.example.ava.hub.IslandCharge
import com.example.ava.hub.IslandTimer
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The island while nothing goes on. The assistant comes out of it and goes back into it. */
val ISLAND_AT_REST = DpSize(104.dp, 34.dp)
private val LEAST_TOP = 5.dp

/** Where the island begins, so that the camera is in it. */
fun islandTop(camera: DpOffset?): Dp =
    ((camera?.y ?: 0.dp) - ISLAND_AT_REST.height / 2).coerceAtLeast(LEAST_TOP)

/** How much room it takes at most while it is small. */
val ISLAND_WIDTH = 284.dp

private val CLOSES_AFTER = 7.seconds

/** The bars only move for a while, so that a phone that plays music all day has nothing to draw. */
private val MOVES_FOR = 12.seconds
private val orange = Color(0xFFFF9F0A)

private enum class Shows(val width: Dp) {
    NOTHING(ISLAND_AT_REST.width), MUTED(172.dp), MEDIA(180.dp), TIMER(204.dp), RINGING(216.dp), CHARGE(238.dp)
}

/** Which of the things is large. */
private enum class Opened { MEDIA, TIMER }

/**
 * The black island around the camera. It grows for a song, a timer or the charger, and a tap makes it
 * large. Without [actions] it is only to look at. [isFaint] draws it as an outline for the always-on
 * display, and it makes room for the assistant while [isCovered].
 */
@Composable
fun HubIsland(
    island: Island,
    cover: ImageBitmap?,
    modifier: Modifier = Modifier,
    camera: DpOffset? = null,
    actions: HubActions? = null,
    isFaint: Boolean = false,
    isCovered: Boolean = false,
    startsOpen: Boolean = false
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val timer = island.timer
    val isRinging = timer?.isRinging == true
    val shows = when {
        isCovered -> Shows.NOTHING
        isRinging -> Shows.RINGING
        island.charge != null -> Shows.CHARGE
        island.media != null -> Shows.MEDIA
        timer != null -> Shows.TIMER
        island.isMuted -> Shows.MUTED
        else -> Shows.NOTHING
    }
    val beside = timer?.takeIf { shows == Shows.MEDIA || shows == Shows.CHARGE }

    var opened by remember { mutableStateOf(if (startsOpen) Opened.MEDIA else null) }
    var touched by remember { mutableIntStateOf(0) }
    LaunchedEffect(isRinging) { if (actions != null) opened = if (isRinging) Opened.TIMER else opened.takeIf { it != Opened.TIMER } }
    if (isCovered || opened == Opened.MEDIA && island.media == null || opened == Opened.TIMER && timer == null) opened = null
    LaunchedEffect(opened, touched) {
        if (opened == null || isRinging) return@LaunchedEffect
        delay(CLOSES_AFTER)
        opened = null
    }

    val open = opened
    val height = ISLAND_AT_REST.height
    val bounce = spring<Dp>(if (open != null) 0.74f else 0.82f, if (open != null) 300f else 380f, 0.1.dp)
    val w by animateDpAsState(if (open != null) (maxWidth - 22.dp).coerceAtMost(420.dp) else shows.width, bounce)
    val h by animateDpAsState(
        when (open) {
            Opened.MEDIA -> 158.dp
            Opened.TIMER -> 96.dp
            null -> height
        }, bounce
    )
    val corner by animateDpAsState(if (open != null) 42.dp else height / 2, spring(1f, 380f))
    // the assistant is a little lower than the island, so it can't stay behind it
    val strength by animateFloatAsState(if (isCovered) 0f else 1f, if (isCovered) tween(90, 90) else tween(1, 230))
    val top = islandTop(camera)
    val middle = maxWidth / 2

    if (open != null) Box(Modifier.fillMaxSize().tap("Close") { opened = null })

    // a second thing gets a circle of its own next to it
    val aside by animateFloatAsState(if (beside != null && open == null) 1f else 0f, spring(0.72f, 300f))
    if (aside > 0.01f) {
        var last by remember { mutableStateOf(beside) }
        if (beside != null) last = beside
        Box(
            Modifier
                .offset(middle - height / 2 + (w / 2 + 7.dp + height / 2) * aside, top)
                .size(height)
                .graphicsLayer { alpha = strength * aside.coerceIn(0f, 1f) }
                .island(CircleShape, isFaint)
                .then(if (actions == null) Modifier else Modifier.press("Timer") { opened = Opened.TIMER }),
            Alignment.Center
        ) { last?.let { TimerRing(it, 22.dp) } }
    }

    Box(
        Modifier
            .offset(middle - w / 2, top)
            .size(w, h)
            .graphicsLayer { alpha = strength }
            .then(
                if (actions == null) Modifier else Modifier
                    .pullDown { opened = null; actions.talk() }
                    .press("Island") {
                        touched++
                        when {
                            open != null -> Unit
                            shows == Shows.MEDIA -> opened = Opened.MEDIA
                            shows == Shows.TIMER || shows == Shows.RINGING -> opened = Opened.TIMER
                            shows == Shows.NOTHING -> actions.talk()
                        }
                    }
            )
            .island(RoundedCornerShape(corner), isFaint)
    ) {
        AnimatedContent(
            open to shows,
            transitionSpec = {
                (fadeIn(tween(200, 90)) + scaleIn(tween(240, 60), 0.9f)) togetherWith fadeOut(tween(80)) using null
            },
            contentKey = { (open, shows) -> open ?: shows }
        ) { (open, shows) ->
            Box(Modifier.fillMaxSize()) {
                when {
                    open == Opened.MEDIA -> LargeMedia(island.media, cover) { touched++; actions?.islandMedia(it) }
                    open == Opened.TIMER -> LargeTimer(timer) { opened = null; actions?.stopRinging() }
                    shows == Shows.MEDIA -> Sides(
                        { Cover(cover, 23.dp, 6.5.dp) }, { Bars(island.media, cover, DpSize(19.dp, 15.dp), !isFaint) }
                    )

                    shows == Shows.TIMER || shows == Shows.RINGING -> Sides(
                        { timer?.let { TimerRing(it, 21.dp) } }, { timer?.let { Countdown(it, 15f) } }
                    )

                    shows == Shows.CHARGE -> island.charge.keep()?.let { Charge(it) }
                    shows == Shows.MUTED -> Sides({ Sign("muted", 19.dp, ringRed) }, { Words("Muted", 13f, color = ringRed) })
                }
            }
        }
    }
}

/** Black glass has no edge on black, so the always-on display gets a line around it. */
private fun Modifier.island(shape: androidx.compose.ui.graphics.Shape, isFaint: Boolean) =
    if (isFaint) border(1.dp, Color.White.copy(alpha = 0.42f), shape).clip(shape)
    else clip(shape).background(Color.Black)

/** Pulling the island down calls the assistant. */
@Composable
private fun Modifier.pullDown(onPull: () -> Unit): Modifier {
    val pull by rememberUpdatedState(onPull)
    return pointerInput(Unit) {
        var way = 0f
        detectVerticalDragGestures(onDragStart = { way = 0f }) { change, by ->
            change.consume()
            val before = way
            way += by
            if (before < 36.dp.toPx() && way >= 36.dp.toPx()) pull()
        }
    }
}

/** The last thing that was there, for what fades away. */
@Composable
private fun <T : Any> T?.keep(): T? {
    val last = remember { mutableStateOf(this) }
    if (this != null) last.value = this
    return last.value
}

@Composable
private fun Sides(left: @Composable () -> Unit, right: @Composable () -> Unit) = Row(
    Modifier.fillMaxSize().padding(start = 7.dp, end = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically
) {
    left()
    right()
}

@Composable
private fun Sign(name: String, size: Dp, color: Color) =
    Canvas(Modifier.size(size)) { drawArt(name, center, this.size.width, color, color.copy(alpha = 0.3f), line = 1.9f) }

@Composable
private fun Cover(cover: ImageBitmap?, side: Dp, corner: Dp) = Canvas(Modifier.size(side)) {
    val outline = smoothCorners(size, corner.toPx())
    if (cover != null) clipPath(outline) { drawImage(cover, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1)) }
    else {
        drawPath(outline, Color.White.copy(alpha = 0.14f))
        drawArt("note", center, size.width * 0.62f, Color.White.copy(alpha = 0.8f), line = 1.7f)
    }
}

/** Bars in the colour of the cover that move with the music, or at least look like it. */
@Composable
private fun Bars(media: HubMedia?, cover: ImageBitmap?, size: DpSize, canMove: Boolean) {
    val color = remember(cover) { cover?.mainColor() ?: Color.White }
    val isPlaying = media?.isPlaying == true
    var time by remember { mutableFloatStateOf(1.7f) }
    LaunchedEffect(media?.title, isPlaying, canMove) {
        if (!isPlaying || !canMove) return@LaunchedEffect
        var before = 0L
        var left = MOVES_FOR.inWholeMilliseconds / 1000f
        while (left > 0) withFrameNanos { now ->
            val passed = if (before == 0L) 0f else ((now - before) / 1e9f).coerceAtMost(0.1f)
            before = now
            // they come to rest slowly
            time += passed * left.coerceAtMost(1f)
            left -= passed
        }
    }
    val life by animateFloatAsState(if (isPlaying) 1f else 0f, tween(300))
    Canvas(Modifier.size(size)) {
        val step = this.size.width / 5
        val bar = step * 0.62f
        for (i in 0 until 5) {
            val wave = 0.5f + 0.3f * sin(time * (5.1f + i * 1.3f) + i * 2.1f) + 0.2f * sin(time * (9.7f - i) + i)
            val tall = (this.size.height * (0.2f + 0.8f * wave) * life).coerceIn(bar, this.size.height)
            drawRoundRect(
                color, Offset(step * (i + 0.5f) - bar / 2, (this.size.height - tall) / 2), Size(bar, tall), CornerRadius(bar / 2)
            )
        }
    }
}

/** The purest of the colours in it, light enough for black. */
private fun ImageBitmap.mainColor(): Color {
    val pixels = toPixelMap()
    var best = Color.White
    var most = 0f
    for (y in 1..11) for (x in 1..11) {
        val it = pixels[width * x / 12, height * y / 12]
        val points = it.purity() * maxOf(it.red, it.green, it.blue)
        if (points > most) {
            most = points
            best = it
        }
    }
    if (most < 0.16f) return Color.White
    val bright = maxOf(best.red, best.green, best.blue)
    val full = Color(best.red / bright, best.green / bright, best.blue / bright)
    return lerp(full, Color.White, 0.22f)
}

/** Goes on once per second while the timer runs. */
@Composable
private fun leftOf(timer: IslandTimer): State<Long> = produceState(timer.leftAt(System.currentTimeMillis()), timer) {
    while (true) {
        value = timer.leftAt(System.currentTimeMillis())
        if (timer.endsAt == null || value <= 0) break
        delay(((value - 1) % 1000 + 1).milliseconds)
    }
}

/** 1:05:00, 4:32 or 0:07. A running timer shows the second that it is in. */
internal fun countdown(left: Long): String {
    val seconds = (left + 999) / 1000
    val minutes = "%d:%02d".format(seconds / 60 % 60, seconds % 60)
    return if (seconds < 3600) minutes else "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}

@Composable
private fun Countdown(timer: IslandTimer, size: Float) {
    val left by leftOf(timer)
    Words(countdown(left), size, color = orange.copy(alpha = if (timer.endsAt == null && !timer.isRinging) 0.6f else 1f))
}

@Composable
private fun TimerRing(timer: IslandTimer, size: Dp) {
    val left by leftOf(timer)
    Canvas(Modifier.size(size)) {
        val line = this.size.width * 0.13f
        val inside = Size(this.size.width - line, this.size.height - line)
        drawCircle(orange.copy(alpha = 0.3f), inside.width / 2, style = Stroke(line))
        val share = if (timer.isRinging) 1f else if (timer.total <= 0) 0f else (left / timer.total.toFloat()).coerceIn(0f, 1f)
        // the hand and the rest of the time go back to the top together
        drawArc(
            orange, -90f, -360 * share, false, Offset(line / 2, line / 2), inside, style = Stroke(line, cap = StrokeCap.Round)
        )
        drawArt("clock", center, this.size.width * 0.62f, orange, line = 2.6f)
    }
}

@Composable
private fun Charge(charge: IslandCharge) {
    val color = if (charge.isCharging) ringGreen else ringRed
    Row(Modifier.fillMaxSize().padding(start = 15.dp, end = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Words(if (charge.isCharging) "Charging" else "Low", 14f)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Words("${charge.level}%", 14f, color = color)
            Canvas(Modifier.size(25.dp, 12.dp)) {
                val body = Size(size.width - 3.dp.toPx(), size.height)
                val corner = CornerRadius(3.8.dp.toPx())
                drawRoundRect(color.copy(alpha = 0.35f), size = body, cornerRadius = corner)
                clipPath(smoothCorners(body, 3.8.dp.toPx())) {
                    drawRect(color, size = Size(body.width * charge.level / 100f, body.height))
                }
                drawRoundRect(
                    color.copy(alpha = 0.35f), Offset(size.width - 2.dp.toPx(), size.height * 0.32f),
                    Size(2.dp.toPx(), size.height * 0.36f), CornerRadius(1.dp.toPx())
                )
            }
        }
    }
}

@Composable
private fun LargeMedia(media: HubMedia?, cover: ImageBitmap?, onDo: (String) -> Unit) {
    val shown = media.keep() ?: return
    Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 22.dp, top = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cover(cover, 58.dp, 13.dp)
            Column(Modifier.weight(1f).padding(horizontal = 13.dp), Arrangement.spacedBy(3.dp)) {
                Words(shown.title, 17f)
                Words(shown.artist.ifEmpty { shown.app }, 14f, color = secondary)
            }
            Bars(shown, cover, DpSize(25.dp, 21.dp), true)
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.Center, Alignment.CenterVertically) {
            for (name in listOf("previous", if (shown.isPlaying) "pause" else "play", "next")) {
                Box(Modifier.size(74.dp, 48.dp).press(name) { onDo(name) }, Alignment.Center) {
                    Sign(name, if (name.startsWith("p") && name != "previous") 31.dp else 25.dp, Color.White)
                }
            }
        }
    }
}

@Composable
private fun LargeTimer(timer: IslandTimer?, onStop: () -> Unit) {
    val shown = timer.keep() ?: return
    Row(
        Modifier.fillMaxSize().padding(start = 21.dp, end = 25.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        TimerRing(shown, 46.dp)
        Column(Modifier.weight(1f).padding(horizontal = 13.dp), Arrangement.spacedBy(2.dp)) {
            Words(shown.name.ifEmpty { "Timer" }, 17f, color = orange)
            Words(
                if (shown.isRinging) "Time is up" else if (shown.endsAt == null) "Paused" else "Say its name to stop it", 13f,
                color = secondary
            )
        }
        if (shown.isRinging) Box(
            Modifier.press("Stop", onClick = onStop).clip(CircleShape).background(orange).padding(horizontal = 24.dp, vertical = 12.dp)
        ) { Words("Stop", 16f, color = Color.Black) }
        else Countdown(shown, 38f)
    }
    Spacer(Modifier)
}
