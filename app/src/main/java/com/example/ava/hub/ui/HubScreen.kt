package com.example.ava.hub.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ava.hub.HubState
import com.example.ava.hub.HubThing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The wallpaper as large as the screen, and its numbers for the glass. */
class HubWallpaper(val image: ImageBitmap, val pixels: Pixels, val toImage: (Pixels) -> ImageBitmap) {
    /** Only its colours, for behind the list of all apps. */
    val soft by lazy { toImage(makeSoft(pixels)) }
}

data class HubTime(
    val time: String,
    val date: String,
    /** The first letters of the last seven days, today is the last one. */
    val letters: List<String>
)

/** NORMAL, a little darker while nobody is near, the thin lines of the always-on display, or only a faint clock. */
enum class HubLook {
    NORMAL, DIM, OUTLINE, DARK;

    /** Whether the wallpaper shines. */
    val isLit get() = this == NORMAL || this == DIM
}

/** A line in the menu of the home screen. [isOn] is null for something that opens. */
class HubOption(val title: String, val note: String, val isOn: Boolean?, val onClick: () -> Unit)

/** Something that an app offers when it is held, for example a chat or a new page. */
class HubShortcut(val label: String, val onClick: () -> Unit)

interface HubHost : HubActions {
    /** [from] is where its icon is on the screen, in pixels. */
    fun launch(app: HubApp, from: Rect) {}
    fun about(app: HubApp) {}
    fun place(app: HubApp, isOnHome: Boolean) {}
    fun shortcuts(app: HubApp): List<HubShortcut> = emptyList()
    fun notifications() {}
}

/** What stays the same when the home screen becomes the always-on display: the page of the widgets, and where everything is. */
class HubMemory {
    internal var page = -1

    /** Around the home screen. The lock screen has other bars, and everything would jump. */
    var insets: PaddingValues? = null
}

/** While the phone is locked: an upward swipe asks Android to open it. */
@Stable
class HubLock(private val onOpen: () -> Unit) {
    internal var isOpening by mutableStateOf(false)
        private set

    fun open() {
        isOpening = true
        onOpen()
    }

    /** It stayed locked. */
    fun stay() {
        isOpening = false
    }
}

private val PAGE_STAYS = 14.seconds
private val STILL_AFTER = 30.seconds

/** The wallpaper is a little larger than the screen, so that no edge shows when it moves. In pixels. */
private const val WALL_EDGE = 9

internal val labelShadow = TextStyle(shadow = Shadow(Color(0xD9101420), Offset(0f, 1.5f), 9f))

/**
 * The home screen. With another [look] it turns into thin lines on black and back, in the same places.
 * [arrival] goes from 0 to 1 when somebody comes back to it. [startsDark] lets it appear out of a dark
 * screen, and with a [lock] it can be looked at but not left.
 */
@Composable
fun HubScreen(
    state: State<HubState>,
    time: HubTime,
    wallpaper: HubWallpaper?,
    cover: ImageBitmap?,
    apps: List<HubApp>,
    allApps: List<HubApp>,
    options: List<HubOption>,
    host: HubHost,
    look: HubLook = HubLook.NORMAL,
    insets: PaddingValues = PaddingValues(),
    shift: Offset = Offset.Zero,
    memory: HubMemory = remember { HubMemory() },
    turnsPages: Boolean = true,
    hasIsland: Boolean = false,
    sheet: HubSheet = remember { HubSheet() },
    arrival: () -> Float = { 1f },
    startsDark: Boolean = false,
    lock: HubLock? = null
) = BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
    val places = remember(maxWidth, maxHeight, insets, apps.size, hasIsland) { HubPlaces(maxWidth, maxHeight, insets, apps.size, hasIsland) }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(host)
    val locked by rememberUpdatedState(lock)
    // how far a finger goes to open the apps, or the lock
    val way = with(density) { maxHeight.toPx() } * 0.4f
    val drawer = rememberPull()
    val exit = rememberPull()
    LaunchedEffect(sheet.areAppsOpen) { drawer.go(sheet.areAppsOpen) }
    LaunchedEffect(lock?.isOpening) { exit.go(lock?.isOpening == true) }

    val lit = rememberStrength(look.isLit, startsDark, swing(0.6f, threshold = 0.002f), tween(700))
    val lines = rememberStrength(look == HubLook.OUTLINE, startsDark, tween(900, 150), tween(260))
    val dark = rememberStrength(look == HubLook.DARK, startsDark, tween(900, 150), tween(260))

    val widgets by remember { derivedStateOf { state.value.widgets.chunked(2) } }
    val pager = rememberPagerState(if (memory.page < 0) widgets.size * 500 else memory.page) { widgets.size.coerceAtLeast(1) * 1000 }
    val touches = remember { Touches() }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { memory.page = it } }
    LaunchedEffect(look.isLit) { if (memory.page >= 0 && memory.page != pager.currentPage) pager.scrollToPage(memory.page) }
    // the lines get a new page each minute, together with the time
    val drawn = remember { arrayOf(time.time) }
    LaunchedEffect(time.time) {
        if (drawn[0] == time.time) return@LaunchedEffect
        drawn[0] = time.time
        if (!look.isLit && turnsPages && widgets.size > 1) pager.scrollToPage(pager.currentPage + 1)
    }
    LaunchedEffect(look.isLit && turnsPages && widgets.size > 1) {
        while (look.isLit && turnsPages && widgets.size > 1) {
            delay(PAGE_STAYS)
            val still = touches.last.elapsedNow()
            if (still < STILL_AFTER || sheet.isAnyOpen) continue
            try {
                pager.animateScrollToPage(pager.currentPage + 1, animationSpec = swing(1.1f))
            } catch (_: CancellationException) {
                // a finger took over
                currentCoroutineContext().ensureActive()
            }
        }
    }

    // the screen behind the sheets
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { Backdrop(layer) }
    CompositionLocalProvider(LocalPoint provides places.point, LocalBackdrop provides backdrop) {
        Box(
            Modifier
                .fillMaxSize()
                .asBackdrop(backdrop)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            touches.last = TimeSource.Monotonic.markNow()
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onLongPress = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        sheet.isMenuOpen = locked == null
                    })
                }
                .draggable(
                    rememberDraggableState { by ->
                        touches.down += by
                        val pull = if (locked != null) exit else drawer
                        if (by < 0 || pull.at > 0) pull.by(-by / way)
                        else if (!touches.isUsed && touches.down > with(density) { 48.dp.toPx() }) {
                            touches.isUsed = true
                            current.notifications()
                        }
                    }, Orientation.Vertical,
                    onDragStarted = { touches.start() },
                    onDragStopped = { speed ->
                        val lock = locked
                        if (lock == null) sheet.areAppsOpen = drawer.letGo(-speed / way)
                        else if (exit.letGo(-speed / way)) lock.open()
                    }
                )
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = shift.x; translationY = shift.y }) {
                if (wallpaper != null) Wall(wallpaper, places, { lit.value }, { maxOf(drawer.at, exit.at) })
                Home(
                    state, time, wallpaper, cover, apps, places, pager, widgets, sheet, current, lock != null,
                    Modifier.graphicsLayer {
                        // it steps back for the apps, goes up when the phone opens, and comes closer when somebody comes back
                        val open = drawer.at
                        val here = arrival()
                        val size = mix(1f, 0.92f, open) * mix(0.93f, 1f, here)
                        scaleX = size
                        scaleY = size
                        translationY = -exit.at * way * 0.8f
                        alpha = smooth(0.12f, 0.9f, lit.value) * (1 - smooth(0f, 0.62f, open)) *
                                (1 - smooth(0.1f, 0.9f, exit.at)) * smooth(0f, 0.7f, here)
                        // one finished picture while it moves
                        compositingStrategy = if (alpha < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    }
                )
                if (lines.isSeen) Lines(
                    state, time, apps, cover, places, widgets.getOrNull(pager.currentPage.mod(widgets.size.coerceAtLeast(1))).orEmpty(),
                    Modifier.graphicsLayer { alpha = lines.value }
                )
            }
            AllApps(
                allApps, insets, drawer, way, sheet.areAppsOpen, { app, at -> sheet.hold(app, at) }, { sheet.areAppsOpen = false }
            ) { app, at -> host.launch(app, at) }
            val dim = rememberStrength(look == HubLook.DIM, false, tween(1500), tween(300))
            if (dim.isSeen) Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black.copy(alpha = dim.value * 0.28f)) }
        }

        LightSheet(state, sheet.light, host) { sheet.light = null }
        AppMenu(sheet.app, sheet.appAt, apps, host, insets) { sheet.app = null }
        Sheet(sheet.isMenuOpen, { sheet.isMenuOpen = false }) {
            for (option in options) MenuLine(option.title, option.note, option.isOn) {
                if (option.isOn == null) sheet.isMenuOpen = false
                option.onClick()
            }
        }
        if (dark.isSeen) DarkClock(time, shift, Modifier.graphicsLayer { alpha = dark.value })
        if (lock != null) LockHint(places.below) { lit.value * (1 - smooth(0f, 0.3f, exit.at)) }
    }
}

/** What fingers did, which changes far too often to compose anything for it. */
private class Touches {
    var last = TimeSource.Monotonic.markNow()
    var down = 0f
    var isUsed = false

    fun start() {
        down = 0f
        isUsed = false
    }
}

/** How visible something is, read while it is drawn. */
@Stable
internal class Strength(private val moving: Animatable<Float, *>, isShown: State<Boolean>) {
    val value get() = moving.value
    val isSeen by derivedStateOf { isShown.value || moving.value > 0f }
}

@Composable
internal fun rememberStrength(
    isShown: Boolean, startsAtZero: Boolean, comes: AnimationSpec<Float>, goes: AnimationSpec<Float>
): Strength {
    val moving = remember { Animatable(if (isShown && !startsAtZero) 1f else 0f) }
    val wanted = rememberUpdatedState(isShown)
    LaunchedEffect(isShown) { moving.animateTo(if (isShown) 1f else 0f, if (isShown) comes else goes) }
    return remember { Strength(moving, wanted) }
}

/** The wallpaper. It gets light with [lit], and with [open] it comes closer and only its colours stay. */
@Composable
private fun Wall(wallpaper: HubWallpaper, places: HubPlaces, lit: () -> Float, open: () -> Float) {
    val soft = produceState<ImageBitmap?>(null, wallpaper) {
        value = withContext(Dispatchers.Default) { wallpaper.soft.also { it.prepareToDraw() } }
    }.value
    Canvas(Modifier.fillMaxSize()) {
        val light = lit()
        if (light <= 0f) return@Canvas
        val apps = open().coerceAtMost(1f)
        val from = IntOffset(-WALL_EDGE, -WALL_EDGE)
        val whole = IntSize(size.width.roundToInt() + 2 * WALL_EDGE, size.height.roundToInt() + 2 * WALL_EDGE)
        scale(1 + 0.05f * apps + 0.07f * (1 - light)) {
            if (apps < 1f || soft == null) drawImage(wallpaper.image, dstOffset = from, dstSize = whole, alpha = light)
            if (apps > 0f && soft != null)
                drawImage(soft, dstOffset = from, dstSize = whole, alpha = apps * light, filterQuality = FilterQuality.Medium)
        }
        // the clock and the status bar have to be readable on a pale sky too
        drawRect(
            Brush.verticalGradient(
                0f to Color(0x8A202632), 0.55f to Color(0x4D202632), 1f to Color.Transparent,
                endY = (places.firstTop + places.areaHeight * 0.3f).toPx()
            ), alpha = light * (1 - apps)
        )
        if (apps > 0f) drawRect(Color(0x8A0A0D16), alpha = apps * light)
    }
}

/** Everything on the wallpaper: the clock, the widgets, their dots, the apps and the dock. */
@Composable
private fun Home(
    state: State<HubState>, time: HubTime, wallpaper: HubWallpaper?, cover: ImageBitmap?, apps: List<HubApp>, places: HubPlaces,
    pager: PagerState, widgets: List<List<String>>, sheet: HubSheet, host: HubHost, isLocked: Boolean, modifier: Modifier
) = Box(modifier.fillMaxSize()) {
    val point = places.point
    val density = LocalDensity.current
    val hold = { app: HubApp, at: Rect -> if (!isLocked) sheet.hold(app, at) }
    Clock(time, Modifier.offset(y = places.top).fillMaxWidth().height(places.headerHeight).graphicsLayer(), isLocked)

    val radius = with(density) { (point * WIDGET_RADIUS).toPx() }
    for (y in listOf(places.firstTop, places.secondTop)) Box(Modifier.offset(places.left, y)) {
        Glass(rememberGlass(wallpaper, places.left, y, places.areaWidth, places.areaHeight, radius, point), places.areaWidth, places.areaHeight, radius) {}
    }
    if (widgets.isNotEmpty()) {
        HorizontalPager(
            pager, Modifier.offset(places.left, places.firstTop).size(places.areaWidth, places.areaHeight * 2 + places.gap).clipToBounds(),
            beyondViewportPageCount = 1
        ) { page ->
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    // it slides only a little inside of the glass and fades meanwhile
                    val away = pager.currentPage - page + pager.currentPageOffsetFraction
                    translationX = away * size.width * 0.62f
                    alpha = 1 - smooth(0f, 0.6f, abs(away))
                    val closer = mix(1f, 0.94f, abs(away).coerceAtMost(1f))
                    scaleX = closer
                    scaleY = closer
                    compositingStrategy = CompositingStrategy.Offscreen
                }
            ) {
                widgets[page % widgets.size].forEachIndexed { i, kind ->
                    Box(Modifier.offset(y = (places.areaHeight + places.gap) * i).size(places.areaWidth, places.areaHeight)) {
                        HubWidget(kind, state, time.letters, cover, host) { sheet.light = it }
                    }
                }
            }
        }
        Dots(widgets.size, pager, Modifier.offset(y = places.dotsTop).fillMaxWidth())
    }

    val grid = apps.dropLast(places.dockCount).chunked(places.rows * 4)
    val appPager = rememberPagerState { grid.size }
    HorizontalPager(
        appPager, Modifier.offset(y = places.appsTop).fillMaxWidth().height((places.cellHeight + places.spare) * places.rows),
        beyondViewportPageCount = 1
    ) { page ->
        Column(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .padding(horizontal = places.left - point * 4)
        ) {
            for (row in grid.getOrNull(page).orEmpty().chunked(4)) Row(Modifier.fillMaxWidth().height(places.cellHeight + places.spare)) {
                for (app in row) AppCell(app, 60f, Modifier.weight(1f), labelShadow, hold, host::launch)
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    if (places.dockCount > 0) {
        val dockRadius = with(density) { (point * 31).toPx() }
        Box(Modifier.offset(places.left, places.dockTop)) {
            Glass(
                rememberGlass(wallpaper, places.left, places.dockTop, places.areaWidth, places.dockHeight, dockRadius, point),
                places.areaWidth, places.dockHeight, dockRadius
            ) {
                Row(Modifier.fillMaxSize().padding(horizontal = point * 6), verticalAlignment = Alignment.CenterVertically) {
                    for (app in apps.takeLast(places.dockCount)) AppCell(app, 57f, Modifier.weight(1f), null, hold, host::launch)
                }
            }
        }
    }
}

/** What is open on top of the home screen. */
@Stable
class HubSheet {
    var areAppsOpen by mutableStateOf(false)
    var isMenuOpen by mutableStateOf(false)
    var light by mutableStateOf<HubThing?>(null)

    /** The app whose menu is open, and where its icon is. */
    var app by mutableStateOf<HubApp?>(null)
    var appAt = Rect.Zero
        private set
    val isAnyOpen get() = areAppsOpen || isMenuOpen || light != null || app != null

    fun hold(app: HubApp, at: Rect) {
        appAt = at
        this.app = app
    }

    /** Closes what is on top and returns whether there was something. */
    fun back(): Boolean {
        when {
            app != null -> app = null
            light != null -> light = null
            isMenuOpen -> isMenuOpen = false
            areAppsOpen -> areAppsOpen = false
            else -> return false
        }
        return true
    }

    fun close() {
        while (back()) Unit
    }
}

@Composable
private fun rememberGlass(
    wallpaper: HubWallpaper?, x: Dp, y: Dp, width: Dp, height: Dp, radius: Float, point: Dp
): ImageBitmap? {
    if (wallpaper == null) return null
    val density = LocalDensity.current
    return produceState<ImageBitmap?>(null, wallpaper, x, y, width, height) {
        value = withContext(Dispatchers.Default) {
            with(density) {
                val area = Rect(Offset(x.toPx(), y.toPx()), Size(width.toPx(), height.toPx()))
                wallpaper.toImage(
                    makeGlass(
                        wallpaper.pixels, wallpaper.pixels.width / wallpaper.image.width.toFloat(),
                        area, radius, point.toPx()
                    )
                ).also { it.prepareToDraw() }
            }
        }
    }.value
}

@Composable
internal fun Clock(time: HubTime, modifier: Modifier, isLocked: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val fonts = LocalHubFonts.current
    val point = LocalPoint.current
    val isOutline = LocalIsOutline.current
    Canvas(modifier) {
        val k = point.toPx()
        val date = measurer.measure(
            time.date, labelShadow.copy(
                color = Color.White.copy(alpha = 0.92f), fontSize = (17 * k).toSp(), fontWeight = FontWeight.Bold,
                fontFamily = fonts.display
            )
        )
        val side = if (isLocked) 19 * k else 0f
        val left = (size.width - date.size.width - side) / 2
        if (isLocked) drawArt("lock", Offset(left + 6 * k, 2 * k + date.size.height / 2), 17 * k, Color.White.copy(alpha = 0.92f), line = 2f)
        drawText(date, topLeft = Offset(left + side, 2 * k))
        val style = TextStyle(
            fontSize = (97 * k).toSp(), fontWeight = FontWeight.Bold, fontFamily = fonts.display,
            letterSpacing = (-2.6f * k).toSp()
        )
        val digits = measurer.measure(time.time, style)
        // the middle of the digits, whatever the font leaves around them
        val at = Offset((size.width - digits.size.width) / 2, 101 * k - digits.firstBaseline)
        if (!isOutline) drawText(
            digits, Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.97f), 1f to Color(0xFFDDE2EA).copy(alpha = 0.80f),
                startY = at.y + 26 * k, endY = at.y + 104 * k
            ), at, shadow = Shadow(Color(0x73101828), Offset(0f, 2.2f * k), 9 * k),
            // Android keeps the style and shadow of the last time if none is given
            drawStyle = Fill
        )
        // the bright line where glass catches the light from above
        drawText(
            digits, Brush.verticalGradient(
                0f to Color.White, 0.5f to Color.White.copy(alpha = if (isOutline) 0.75f else 0.25f),
                1f to Color.White.copy(alpha = 0.9f),
                startY = at.y + 26 * k, endY = at.y + 104 * k
            ), at, shadow = Shadow.None, drawStyle = Stroke((if (isOutline) 1.5f else 1.1f) * k)
        )
    }
}

/** One dot for each page. The one of this page is a longer line, which goes over to the next one with the finger. */
@Composable
private fun Dots(count: Int, pager: PagerState, modifier: Modifier) {
    val point = LocalPoint.current
    if (count > 1) Canvas(modifier.height(point * 5)) {
        val k = point.toPx()
        val now = (pager.currentPage % count) + pager.currentPageOffsetFraction
        val step = 11 * k
        val more = 9 * k
        var x = (size.width - (count - 1) * step - more) / 2
        for (i in 0 until count) {
            // the last page is next to the first one
            val far = abs(now - i).let { minOf(it, count - it) }.coerceAtMost(1f)
            val wide = size.height + more * (1 - far)
            drawRoundRect(
                Color.White.copy(alpha = mix(0.95f, 0.36f, far)), Offset(x - size.height / 2, 0f), Size(wide, size.height),
                androidx.compose.ui.geometry.CornerRadius(size.height / 2)
            )
            x += step + more * (1 - far)
        }
    }
}

/** While a film runs, and at night if that is wanted: black, with a faint clock that wanders a little. */
@Composable
internal fun DarkClock(time: HubTime, shift: Offset, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        Column(
            Modifier.graphicsLayer {
                translationX = shift.x * 3
                translationY = shift.y * 7
            },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Words(time.date, 17f, color = Color(0xFF77787E))
            Words(time.time, 104f, color = Color(0xFF8C8D93))
        }
    }
}

/** How to get in, below everything else. */
@Composable
private fun LockHint(room: Dp, strength: () -> Float) = Box(
    Modifier.fillMaxSize().graphicsLayer { alpha = strength(); transformOrigin = TransformOrigin.Center }, Alignment.BottomCenter
) {
    Words(
        "Swipe up to unlock", 13f, Modifier.padding(bottom = ((room - 17.dp) / 2).coerceAtLeast(2.dp)),
        Color.White.copy(alpha = 0.8f), style = labelShadow
    )
}
