package com.example.ava.hub.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ava.hub.HubMedia
import com.example.ava.hub.MouseOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Whether the computer takes this phone as its mouse. */
enum class MousePhase { CONNECTING, NO_PC, STARTING, ASKING, REFUSED, OTHER_PC, OLD_PC, READY }

data class MouseView(
    val phase: MousePhase = MousePhase.CONNECTING,
    /** The number that the computer shows too. */
    val code: String = "",
    val name: String = "",
    val volume: Int = 0,
    val isMuted: Boolean = false,
    /** What the computer couldn't do the last time, and how often that was. */
    val problem: String = "",
    val problems: Int = 0
)

/** What is in front on the computer. Without an [id] it is only the desktop. */
class PcWindow(val id: String, val name: String)

internal interface MouseHost : MouseHands, KeyHands {
    fun button(button: Int, isDown: Boolean)
    fun volume(level: Int)

    /** Asks the computer again. */
    fun again()

    /** The number is the same as on the computer. */
    fun trust()
    fun turnOn()
    fun change(options: MouseOptions)
    suspend fun front(): PcWindow?
    fun close(window: PcWindow, force: Boolean)
}

internal enum class MousePanel { SOUND, KEYS }

/** What is open on the trackpad's screen. */
@Stable
internal class MouseMemory {
    var panel by mutableStateOf<MousePanel?>(null)
    var areOptionsOpen by mutableStateOf(false)
    var leaves by mutableStateOf<PcWindow?>(null)
    val isAnyOpen get() = panel != null || areOptionsOpen || leaves != null

    /** Closes what is on top and returns whether there was something. */
    fun back(): Boolean {
        when {
            leaves != null -> leaves = null
            areOptionsOpen -> areOptionsOpen = false
            panel != null -> panel = null
            else -> return false
        }
        return true
    }
}

private val EDGE = 14.dp
private val GAP = 10.dp
private val blue = Color(0xFF0A84FF)
private val red = Color(0xFFFF453A)
private val keyFill = Color.White.copy(alpha = 0.11f)
private const val REPEATS_AFTER = 380L
private const val REPEATS_EVERY = 65L

/** The phone as the trackpad and keyboard of the computer. [insets] include the phone's own keyboard. */
@Composable
internal fun MouseScreen(
    view: MouseView, options: MouseOptions, wallpaper: HubWallpaper?, media: HubMedia?, cover: ImageBitmap?, canTurnOn: Boolean,
    host: MouseHost, insets: PaddingValues, isTyping: Boolean, memory: MouseMemory = remember { MouseMemory() }
) = Box(Modifier.fillMaxSize().background(Color.Black)) {
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { Backdrop(layer) }
    val scope = rememberCoroutineScope()
    val isReady = view.phase == MousePhase.READY
    var note by remember { mutableStateOf("") }
    var notes by remember { mutableIntStateOf(0) }
    fun tell(text: String) {
        note = text
        notes++
    }
    LaunchedEffect(view.problems) { if (view.problems > 0) tell(view.problem) }
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize().asBackdrop(backdrop)) {
            // the glass on the wallpaper has a backdrop of its own, because the sheets are above both
            val below = rememberGraphicsLayer()
            val behind = remember(below) { Backdrop(below) }
            Box(Modifier.fillMaxSize().asBackdrop(behind)) { Wall(wallpaper) }
            CompositionLocalProvider(LocalBackdrop provides behind) {
                Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = EDGE), Arrangement.spacedBy(GAP)) {
                    Header(view, memory)
                    LiquidGlass(36.dp, Modifier.weight(1f).fillMaxWidth(), isTouchable = false) {
                        Pad(options, host, isReady)
                        Cover(view, canTurnOn, host)
                        Note(note, notes, Modifier.align(Alignment.BottomCenter))
                    }
                    if (!isTyping) MouseButtons(options.isLefty, isReady, host)
                    AnimatedVisibility(
                        memory.panel != null, Modifier.fillMaxWidth(),
                        enter = expandVertically(swing(0.38f, 0.9f)) + fadeIn(swing(0.3f)),
                        exit = shrinkVertically(swing(0.32f)) + fadeOut(swing(0.2f))
                    ) {
                        // while it goes away it still shows what it was
                        val last = remember { mutableStateOf(memory.panel) }
                        memory.panel?.let { last.value = it }
                        LiquidGlass(30.dp, Modifier.fillMaxWidth(), isTouchable = false) {
                            if (last.value == MousePanel.SOUND) Sound(view, media, cover, host) else Keyboard(host, memory.panel == MousePanel.KEYS)
                        }
                    }
                    if (!isTyping) Dock(memory, isReady, host) {
                        scope.launch {
                            val window = host.front()
                            when {
                                window == null -> tell("${view.name.ifEmpty { "The PC" }} didn't answer")
                                window.id.isEmpty() -> tell("Nothing is open in front")
                                else -> memory.leaves = window
                            }
                        }
                    }
                }
            }
        }
        Sheet(memory.areOptionsOpen, { memory.areOptionsOpen = false }) { Options(options, host) }
        Leave(memory, host)
    }
}

/** Only the colours of the wallpaper, so that nothing takes the eyes off the computer. */
@Composable
private fun Wall(wallpaper: HubWallpaper?) {
    val soft = produceState<ImageBitmap?>(null, wallpaper) {
        value = withContext(Dispatchers.Default) { wallpaper?.soft?.also { it.prepareToDraw() } }
    }.value
    Canvas(Modifier.fillMaxSize()) {
        if (soft != null) drawImage(soft, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
        else drawRect(Brush.verticalGradient(listOf(Color(0xFF2B3553), Color(0xFF14161F))))
        drawRect(Color(0x4D080A10))
    }
}

@Composable
private fun Header(view: MouseView, memory: MouseMemory) = Row(
    Modifier.fillMaxWidth().height(44.dp), Arrangement.SpaceBetween, Alignment.CenterVertically
) {
    LiquidGlass(22.dp, isTouchable = false) {
        Row(Modifier.height(44.dp).padding(horizontal = 17.dp), verticalAlignment = Alignment.CenterVertically) {
            val color = when (view.phase) {
                MousePhase.READY -> Color(0xFF30D158)
                MousePhase.NO_PC, MousePhase.REFUSED, MousePhase.OLD_PC -> Color(0xFF8E8E93)
                else -> Color(0xFFFF9F0A)
            }
            Canvas(Modifier.size(9.dp)) {
                drawCircle(color.copy(alpha = 0.35f), size.width * 0.9f)
                drawCircle(color)
            }
            Words(view.name.ifEmpty { "PC" }, 16f, Modifier.padding(start = 11.dp))
        }
    }
    LiquidGlass(22.dp, Modifier.press("Settings") { memory.areOptionsOpen = true }) {
        Canvas(Modifier.size(44.dp)) { for (i in -1..1) drawCircle(Color.White, 2.4.dp.toPx(), center + Offset(i * 7.5f.dp.toPx(), 0f)) }
    }
}

@Composable
private fun Pad(options: MouseOptions, host: MouseHost, isReady: Boolean) {
    val haptics = LocalHapticFeedback.current
    val ticks by rememberUpdatedState(options.ticks)
    val glow = remember { Glow() }
    var isDragging by remember { mutableStateOf(false) }
    var wasUsed by remember { mutableStateOf(false) }
    val pad = remember(host) {
        Touchpad(object : MouseHands by host {
            override fun click(button: Int) {
                host.click(button)
                if (ticks) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }

            override fun hold(isDown: Boolean) {
                host.hold(isDown)
                isDragging = isDown
                if (ticks && isDown) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }

            override fun swipe(direction: Swipe) {
                host.swipe(direction)
                if (ticks) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        })
    }
    pad.pointerSpeed = options.pointerSpeed
    pad.scrollSpeed = options.scrollSpeed
    pad.isNatural = options.isNatural
    var touches by remember { mutableIntStateOf(0) }
    LaunchedEffect(touches) { while (pad.isWaiting) withFrameNanos { pad.pass(System.nanoTime() / 1_000_000) } }
    Box(
        Modifier.fillMaxSize().semantics { contentDescription = "Trackpad" }.then(
            if (!isReady) Modifier else Modifier.pointerInput(pad) {
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            // Android took the touch away, for example for its own gesture
                            val isTaken = event.changes.any { !it.pressed && it.previousPressed && it.isConsumed }
                            val down = event.changes.filter { it.pressed }
                            if (isTaken) pad.cancel()
                            else pad.touch(
                                down.map { Finger(it.id.value, it.position.x / density, it.position.y / density) },
                                event.changes.maxOf { it.uptimeMillis }
                            )
                            glow.fingers = down.map { it.position }
                            if (down.isNotEmpty()) wasUsed = true
                            if (pad.isWaiting) touches++
                            for (change in event.changes) change.consume()
                        }
                    }
                } finally {
                    pad.cancel()
                    glow.fingers = emptyList()
                }
            }
        )
    ) {
        Lights(glow, isDragging)
        val hint by animateFloatAsState(if (isReady && !wasUsed) 1f else 0f, swing(0.5f))
        if (hint > 0f) Column(
            Modifier.fillMaxSize().padding(28.dp).graphicsLayer { alpha = hint }, Arrangement.Center, Alignment.CenterHorizontally
        ) {
            Words("Trackpad", 20f, Modifier.padding(bottom = 10.dp), secondary)
            for (line in listOf(
                "Tap to click, with two fingers to right-click", "Two fingers scroll, pinch to zoom",
                "Tap, then hold and move to drag", "Three fingers up show all windows"
            )) Words(line, 13f, Modifier.padding(vertical = 3.dp), Color.White.copy(alpha = 0.42f), TextAlign.Center, 2)
        }
    }
}

@Stable
private class Glow {
    var fingers by mutableStateOf(emptyList<Offset>())
}

/** Soft light below the fingers, which goes out slowly. While something is dragged, the edge shines. */
@Composable
private fun Lights(glow: Glow, isDragging: Boolean) {
    val places = remember { arrayOf(Offset.Zero, Offset.Zero, Offset.Zero) }
    val strengths = List(3) { i -> animateFloatAsState(if (glow.fingers.size > i) 1f else 0f, swing(if (glow.fingers.size > i) 0.16f else 0.55f)) }
    val drag by animateFloatAsState(if (isDragging) 1f else 0f, swing(0.3f))
    Canvas(Modifier.fillMaxSize().clip(SmoothShape(with(androidx.compose.ui.platform.LocalDensity.current) { 36.dp.toPx() }))) {
        glow.fingers.forEachIndexed { i, at -> if (i < places.size) places[i] = at }
        val radius = 92.dp.toPx()
        strengths.forEachIndexed { i, strength ->
            if (strength.value > 0f) drawCircle(
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.20f), 0.35f to Color.White.copy(alpha = 0.085f), 1f to Color.Transparent,
                    center = places[i], radius = radius
                ), radius, places[i], strength.value
            )
        }
        if (drag > 0f) drawPath(smoothCorners(size, 36.dp.toPx()), blue.copy(alpha = drag * 0.85f), style = Stroke(4.dp.toPx()))
    }
}

/** What has to happen before the trackpad works, on it. */
@Composable
private fun Cover(view: MouseView, canTurnOn: Boolean, host: MouseHost) {
    val isShown = view.phase != MousePhase.READY
    val strength by animateFloatAsState(if (isShown) 1f else 0f, swing(0.35f))
    val last = remember { mutableStateOf(view) }
    if (isShown) last.value = view
    if (strength <= 0f) return
    val name = view.name.ifEmpty { "your PC" }
    Column(
        Modifier.fillMaxSize().graphicsLayer { alpha = strength }.padding(horizontal = 26.dp), Arrangement.Center, Alignment.CenterHorizontally
    ) {
        val (title, note) = when (last.value.phase) {
            MousePhase.CONNECTING, MousePhase.READY -> "Connecting…" to ""
            MousePhase.NO_PC -> "${name.replaceFirstChar { it.uppercase() }} isn't there" to
                    if (canTurnOn) "It is off, or Squircle Home isn't running on it." else "Turn it on. It connects by itself after a moment."
            MousePhase.STARTING -> "Starting…" to "This takes about a minute."
            MousePhase.ASKING -> "Allow it on $name" to "Click Allow there if it shows the same number. That is only needed once."
            MousePhase.REFUSED -> "Not allowed" to "Somebody said no on $name, or didn't want it any more."
            MousePhase.OTHER_PC -> "Is this your PC?" to "It isn't the same as before. Go on only if $name has shown the same number."
            MousePhase.OLD_PC -> "Update Squircle Home" to "The one on $name doesn't know this trackpad yet."
        }
        Words(title, 23f, align = TextAlign.Center, lines = 2)
        if (last.value.code.isNotEmpty() && last.value.phase in setOf(MousePhase.ASKING, MousePhase.OTHER_PC))
            Words(last.value.code, 46f, Modifier.padding(top = 14.dp, bottom = 4.dp), align = TextAlign.Center)
        if (note.isNotEmpty()) Words(note, 14.5f, Modifier.padding(top = 9.dp), secondary, TextAlign.Center, 4)
        when (last.value.phase) {
            MousePhase.NO_PC -> if (canTurnOn) Main("Turn on", Modifier.padding(top = 20.dp)) { host.turnOn() }
            MousePhase.REFUSED -> Main("Ask again", Modifier.padding(top = 20.dp)) { host.again() }
            MousePhase.OTHER_PC -> Main("Yes", Modifier.padding(top = 20.dp)) { host.trust() }
            else -> Unit
        }
    }
}

@Composable
private fun Main(text: String, modifier: Modifier = Modifier, color: Color = blue, onClick: () -> Unit) = Box(
    modifier.press(text, onClick = onClick).background(color, SmoothShape(0.5f)).padding(horizontal = 30.dp, vertical = 13.dp),
    Alignment.Center
) { Words(text, 16f) }

/** Something short that goes away by itself. */
@Composable
private fun Note(text: String, count: Int, modifier: Modifier) {
    var isShown by remember { mutableStateOf(false) }
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        isShown = true
        delay(3200)
        isShown = false
    }
    val strength by animateFloatAsState(if (isShown) 1f else 0f, swing(0.3f))
    if (strength > 0f) Box(
        modifier.padding(18.dp).graphicsLayer {
            alpha = strength
            translationY = (1 - strength) * 14.dp.toPx()
        }.background(Color(0xD9101218), SmoothShape(0.5f)).padding(horizontal = 18.dp, vertical = 11.dp)
    ) { Words(text, 14f, align = TextAlign.Center, lines = 3) }
}

/** The left and the right button of the mouse. They can be held. */
@Composable
private fun MouseButtons(isLefty: Boolean, isReady: Boolean, host: MouseHost) = LiquidGlass(26.dp, Modifier.fillMaxWidth(), isTouchable = false) {
    Row(Modifier.fillMaxWidth().height(62.dp).padding(5.dp)) {
        val sides = listOf("Left" to 0, "Right" to 1).let { if (isLefty) it.reversed() else it }
        sides.forEachIndexed { i, (name, button) ->
            if (i > 0) Box(Modifier.padding(horizontal = 4.dp, vertical = 14.dp).fillMaxHeight().width(1.dp).background(Color.White.copy(alpha = 0.16f)))
            Held(name, Modifier.weight(1f).fillMaxHeight(), isReady, 21.dp, Color.Transparent, { host.button(button, true) }, { host.button(button, false) }) {
                Words(name, 15f, color = if (isReady) secondary else Color.White.copy(alpha = 0.3f))
            }
        }
    }
}

/** A key that knows when it goes down and up again. */
@Composable
private fun Held(
    label: String, modifier: Modifier, isReady: Boolean, corner: Dp, fill: Color, onDown: () -> Unit, onUp: () -> Unit = {},
    content: @Composable () -> Unit
) {
    var isDown by remember { mutableStateOf(false) }
    val light by animateFloatAsState(if (isDown) 1f else 0f, swing(if (isDown) 0.08f else 0.35f))
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    val haptics = LocalHapticFeedback.current
    val radius = with(androidx.compose.ui.platform.LocalDensity.current) { corner.toPx() }
    Box(
        modifier
            .graphicsLayer {
                scaleX = 1 - 0.035f * light
                scaleY = scaleX
            }
            .semantics {
                contentDescription = label
                onClick { down(); up(); true }
            }
            .then(
                if (!isReady) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        isDown = true
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        down()
                        try {
                            do {
                                val event = awaitPointerEvent()
                                for (change in event.changes) change.consume()
                            } while (event.changes.any { it.pressed })
                        } finally {
                            isDown = false
                            up()
                        }
                    }
                }
            )
            .background(fill, SmoothShape(radius))
            .background(Color.White.copy(alpha = 0.22f * light), SmoothShape(radius)),
        Alignment.Center
    ) { content() }
}

@Composable
private fun Dock(memory: MouseMemory, isReady: Boolean, host: MouseHost, onLeave: () -> Unit) = LiquidGlass(30.dp, Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 9.dp).graphicsLayer { alpha = if (isReady) 1f else 0.45f }) {
        DockIcon("Windows", "windows", false, isReady) { host.press(listOf("win")) }
        DockIcon("Switch", "switch", false, isReady) { host.press(listOf("win", "tab")) }
        DockIcon("Exit game", "exit", false, isReady, onLeave)
        for ((panel, name, art) in listOf(Triple(MousePanel.SOUND, "Sound", "sound"), Triple(MousePanel.KEYS, "Keyboard", "keys")))
            DockIcon(name, art, memory.panel == panel, isReady) { memory.panel = if (memory.panel == panel) null else panel }
    }
}

@Composable
private fun RowScope.DockIcon(label: String, art: String, isOn: Boolean, isReady: Boolean, onClick: () -> Unit) {
    val on by animateFloatAsState(if (isOn) 1f else 0f, swing(0.3f))
    // it can become possible later, and press() keeps what it began with
    val click = { if (isReady) onClick() }
    Column(Modifier.weight(1f).press(label, onClick = click), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(44.dp)) {
            drawCircle(Color.White.copy(alpha = 0.1f))
            if (on > 0f) drawCircle(Color.White, size.width / 2 * mix(0.6f, 1f, on), alpha = on)
            drawArt(art, center, 23.dp.toPx(), if (on > 0.5f) Color(0xFF16181F) else Color.White, Color.Transparent, line = 1.8f)
        }
        Words(label, 11f, Modifier.padding(top = 5.dp), secondary, TextAlign.Center)
    }
}

// ---- Sound

@Composable
private fun Sound(view: MouseView, media: HubMedia?, cover: ImageBitmap?, host: MouseHost) = Column(Modifier.padding(16.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val hasSong = media != null && (media.title.isNotEmpty() || media.artist.isNotEmpty())
        Box(Modifier.size(50.dp).clip(SmoothShape(0.26f)).background(Color.White.copy(alpha = 0.12f)), Alignment.Center) {
            if (cover != null && hasSong) Canvas(Modifier.fillMaxSize()) {
                drawImage(cover, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
            } else Canvas(Modifier.size(24.dp)) { drawArt("note", center, size.width, secondary, Color.Transparent, line = 1.8f) }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 6.dp)) {
            Words(if (hasSong) media.title else "Nothing plays", 15f)
            val note = if (hasSong) media.artist.ifEmpty { media.app } else ""
            if (note.isNotEmpty()) Words(note, 13f, Modifier.padding(top = 2.dp), secondary)
        }
        for ((key, art, side) in listOf(
            Triple("previous", "previous", 21), Triple("play", if (media?.isPlaying == true) "pause" else "play", 27), Triple("next", "next", 21)
        )) Box(Modifier.size(46.dp).press(key.replaceFirstChar { it.uppercase() }) { host.press(listOf(key)) }, Alignment.Center) {
            Canvas(Modifier.size(side.dp)) { drawArt(art, center, size.width, Color.White) }
        }
    }
    Spacer(Modifier.height(14.dp))
    Volume(view, host)
}

/** As thick as Apple's. A tap on the loudspeaker turns the sound off. */
@Composable
private fun Volume(view: MouseView, host: MouseHost) {
    // the finger counts until a moment after it is gone, the computer answers later
    var own by remember { mutableStateOf<Int?>(null) }
    var goes by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val now by rememberUpdatedState(own ?: view.volume)
    val level by animateFloatAsState(if (view.isMuted && own == null) 0f else now / 100f, swing(if (own == null) 0.35f else 0.09f))
    val haptics = LocalHapticFeedback.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(
            Modifier.weight(1f).height(52.dp).semantics { contentDescription = "Volume" }.pointerInput(host) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    goes?.cancel()
                    // it moves with the finger from where it was, so nothing gets loud at once
                    val began = now
                    var way = 0f
                    drag(down.id) {
                        way += it.position.x - it.previousPosition.x
                        it.consume()
                        val new = (began + way / size.width * 100).roundToInt().coerceIn(0, 100)
                        if (new != own) {
                            if (new == 0 || new == 100) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            own = new
                            host.volume(new)
                        }
                    }
                    goes = scope.launch {
                        delay(1200)
                        own = null
                    }
                }
            }
        ) {
            clipPath(smoothCorners(size, 19.dp.toPx())) {
                drawRect(Color.White.copy(alpha = 0.13f))
                drawRect(Color.White.copy(alpha = 0.92f), size = Size(size.width * level, size.height))
            }
            drawArt(
                if (level <= 0f) "soundoff" else "sound", Offset(28.dp.toPx(), size.height / 2), 24.dp.toPx(),
                if (level > 0.1f) Color(0xFF3A3D47) else Color.White, Color.Transparent, line = 1.8f
            )
        }
        Spacer(Modifier.width(10.dp))
        Held("Mute", Modifier.size(52.dp), true, 19.dp, if (view.isMuted) Color.White.copy(alpha = 0.9f) else keyFill, { host.press(listOf("mute")) }) {
            Canvas(Modifier.size(24.dp)) {
                drawArt("soundoff", center, size.width, if (view.isMuted) Color(0xFF16181F) else Color.White, Color.Transparent, line = 1.8f)
            }
        }
    }
}

// ---- Settings and leaving a game

@Composable
private fun ColumnScope.Options(options: MouseOptions, host: MouseHost) {
    Words("Trackpad", 22f, Modifier.align(Alignment.Start).padding(bottom = 14.dp))
    Speed("Pointer speed", options.pointerSpeed) { host.change(options.copy(pointerSpeed = it)) }
    Speed("Scroll speed", options.scrollSpeed) { host.change(options.copy(scrollSpeed = it)) }
    MenuLine("Natural scrolling", "The page moves with your fingers", options.isNatural) { host.change(options.copy(isNatural = !options.isNatural)) }
    MenuLine("Left-handed", "Swaps the two buttons", options.isLefty) { host.change(options.copy(isLefty = !options.isLefty)) }
    MenuLine("Vibration", "A short tick for each click", options.ticks) { host.change(options.copy(ticks = !options.ticks)) }
}

@Composable
private fun Speed(title: String, value: Float, onChange: (Float) -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
    var own by remember { mutableStateOf(value) }
    val change by rememberUpdatedState(onChange)
    Words(title, 17f, Modifier.padding(bottom = 9.dp))
    Canvas(
        Modifier.fillMaxWidth().height(34.dp).semantics { contentDescription = title }.pointerInput(Unit) {
            awaitEachGesture {
                fun pick(x: Float) {
                    own = 1 + 9 * ((x - 17.dp.toPx()) / (size.width - 34.dp.toPx())).coerceIn(0f, 1f)
                    change(own)
                }

                val down = awaitFirstDown()
                down.consume()
                pick(down.position.x)
                drag(down.id) {
                    it.consume()
                    pick(it.position.x)
                }
            }
        }
    ) {
        val r = 17.dp.toPx()
        val x = r + (size.width - 2 * r) * (own - 1) / 9
        val line = 6.dp.toPx()
        drawLine(Color.White.copy(alpha = 0.18f), Offset(line, center.y), Offset(size.width - line, center.y), line, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(blue, Offset(line, center.y), Offset(x, center.y), line, androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(Color.Black.copy(alpha = 0.18f), r * 0.86f, Offset(x, center.y + 2.dp.toPx()))
        drawCircle(Color.White, r * 0.82f, Offset(x, center.y))
    }
}

/** Closes what is in front, which is a game most of the time. */
@Composable
private fun Leave(memory: MouseMemory, host: MouseHost) {
    val last = remember { mutableStateOf<PcWindow?>(null) }
    memory.leaves?.let { last.value = it }
    var isClosing by remember(memory.leaves) { mutableStateOf(false) }
    var hangs by remember(memory.leaves) { mutableStateOf(false) }
    val close = { memory.leaves = null }
    Sheet(memory.leaves != null, close) {
        val window = last.value ?: return@Sheet
        LaunchedEffect(isClosing) {
            if (!isClosing) return@LaunchedEffect
            repeat(6) {
                delay(1000)
                val now = host.front()
                if (now != null && now.id != window.id) return@LaunchedEffect close()
            }
            isClosing = false
            hangs = true
        }
        Words(if (hangs) "${window.name} is still open" else "Close ${window.name}?", 21f, align = TextAlign.Center, lines = 3)
        Words(
            if (hangs) "It may be asking something on the screen. If it hangs, you can end it. What isn't saved is lost then."
            else "It closes like with its own X. Save first if the game doesn't do that by itself.",
            14.5f, Modifier.padding(top = 9.dp, bottom = 20.dp), secondary, TextAlign.Center, 5
        )
        Wide(if (isClosing) "Closing…" else if (hangs) "End it now" else "Close", red) {
            if (hangs) close()
            if (!isClosing) host.close(window, hangs)
            if (!hangs) isClosing = true
        }
        Wide(if (hangs) "Look at the screen" else "Only go to the desktop") {
            if (!hangs) host.press(listOf("win", "d"))
            close()
        }
    }
}

@Composable
private fun Wide(text: String, color: Color = Color.White.copy(alpha = 0.14f), onClick: () -> Unit) = Box(
    Modifier.padding(top = 9.dp).fillMaxWidth().press(text, onClick = onClick).background(color, SmoothShape(0.5f)).padding(vertical = 15.dp),
    Alignment.Center
) { Words(text, 16f) }

// ---- The keyboard

private val shortcuts = listOf(
    "Copy" to "ctrl c", "Paste" to "ctrl v", "Undo" to "ctrl z", "Select all" to "ctrl a", "Alt + Tab" to "alt tab", "Desktop" to "win d",
    "Close window" to "alt f4", "Full screen" to "f11", "Screenshot" to "win shift s", "Task Manager" to "ctrl shift esc",
    "New tab" to "ctrl t", "Close tab" to "ctrl w", "Back" to "back", "Search" to "win s"
)

@Composable
private fun Keyboard(host: MouseHost, isOpen: Boolean) = Column(Modifier.padding(12.dp), Arrangement.spacedBy(7.dp)) {
    var held by remember { mutableStateOf(emptySet<String>()) }
    fun press(vararg keys: String) {
        host.press(held.toList() + keys.filter { it !in held })
        held = emptySet()
    }
    Row(Modifier.fillMaxWidth().height(46.dp), Arrangement.spacedBy(7.dp)) {
        TypingField(host, held, { held = emptySet() }, isOpen, Modifier.weight(1f).fillMaxHeight())
        Key("Backspace", art = "erase", weight = 0f, repeats = true) { press("backspace") }
        Key("Enter", art = "enter", weight = 0f) { press("enter") }
    }
    Row(Modifier.fillMaxWidth().height(42.dp), Arrangement.spacedBy(7.dp)) {
        Key("Esc") { press("esc") }
        Key("Tab") { press("tab") }
        for (name in listOf("Ctrl", "Alt", "Shift")) {
            val key = name.lowercase()
            Key(name, isOn = key in held) { held = if (key in held) held - key else held + key }
        }
        Key("Del", repeats = true) { press("delete") }
    }
    Row(Modifier.fillMaxWidth().height(42.dp), Arrangement.spacedBy(7.dp)) {
        Key("Home", 1.25f) { press("home") }
        for (name in listOf("Left", "Up", "Down", "Right")) Key(name, art = name.lowercase(), repeats = true) { press(name.lowercase()) }
        Key("End", 1.25f) { press("end") }
    }
    Shortcuts { press(*it.split(' ').toTypedArray()) }
}

@Composable
private fun Shortcuts(onPress: (String) -> Unit) = androidx.compose.foundation.lazy.LazyRow(
    Modifier.fillMaxWidth().height(38.dp).clip(SmoothShape(0.4f)), horizontalArrangement = Arrangement.spacedBy(7.dp)
) {
    items(shortcuts.size) { i ->
        val (name, keys) = shortcuts[i]
        Box(
            Modifier.press(name) { onPress(keys) }.fillMaxHeight().background(keyFill, SmoothShape(0.5f)).padding(horizontal = 15.dp), Alignment.Center
        ) { Words(name, 13f) }
    }
}

/** One key. Without a [weight] it is as wide as it is high. */
@Composable
private fun RowScope.Key(
    label: String, weight: Float = 1f, art: String = "", isOn: Boolean = false, repeats: Boolean = false, onPress: () -> Unit
) {
    val press by rememberUpdatedState(onPress)
    val scope = rememberCoroutineScope()
    var goes by remember { mutableStateOf<Job?>(null) }
    val color = if (isOn) Color(0xFF16181F) else Color.White
    Held(
        label, (if (weight > 0) Modifier.weight(weight) else Modifier.width(50.dp)).fillMaxHeight(), true, 13.dp,
        if (isOn) Color.White.copy(alpha = 0.92f) else keyFill,
        onDown = {
            press()
            if (repeats) goes = scope.launch {
                delay(REPEATS_AFTER)
                while (true) {
                    press()
                    delay(REPEATS_EVERY)
                }
            }
        },
        onUp = { goes?.cancel() }
    ) {
        if (art.isEmpty()) Words(label, 14f, color = color)
        else Canvas(Modifier.size(20.dp)) { drawArt(art, center, size.width, color, Color.Transparent, line = 2f) }
    }
}
