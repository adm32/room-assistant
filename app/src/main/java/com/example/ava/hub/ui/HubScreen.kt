package com.example.ava.hub.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ava.hub.AssistantView
import com.example.ava.hub.HubState
import com.example.ava.hub.HubThing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

@Immutable
class HubApp(val key: String, val label: String, val icon: ImageBitmap)

/** The wallpaper as large as the screen, and its numbers for the glass. */
class HubWallpaper(val image: ImageBitmap, val pixels: Pixels, val toImage: (Pixels) -> ImageBitmap)

data class HubTime(
    val time: String,
    val date: String,
    /** The first letters of the last seven days, today is the last one. */
    val letters: List<String>
)

/** NORMAL, a little darker while nobody is near, or only a faint clock. */
enum class HubLook { NORMAL, DIM, DARK }

/** A line in the menu of the home screen. [isOn] is null for something that opens. */
class HubOption(val title: String, val note: String, val isOn: Boolean?, val onClick: () -> Unit)

interface HubHost : HubActions {
    fun launch(app: HubApp) {}
    fun about(app: HubApp) {}
    fun place(app: HubApp, isOnHome: Boolean) {}
}

private val PAGE_STAYS = 14.seconds
private val STILL_AFTER = 30.seconds

private val labelShadow = Shadow(Color(0xD9101420), Offset(0f, 1.5f), 9f)

@Composable
fun HubScreen(
    state: HubState,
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
    firstPage: Int = 0,
    turnsPages: Boolean = true,
    sheet: HubSheet = remember { HubSheet() }
) = BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
    val point = ((maxWidth - 32.dp) / WIDGET_WIDTH).coerceAtMost(1.3.dp)
    val density = LocalDensity.current
    val areaWidth = point * WIDGET_WIDTH
    val areaHeight = point * WIDGET_HEIGHT
    val left = (maxWidth - areaWidth) / 2
    val gap = point * 12
    val top = insets.calculateTopPadding() + point * 6
    val bottom = maxHeight - maxOf(insets.calculateBottomPadding() + point * 4, point * 14)
    val dockHeight = point * 84
    val cellHeight = point * 82

    // what is left over is shared between the parts
    val headerHeight = point * 108
    val fixed = headerHeight + areaHeight * 2 + gap + point * 14
    val dockCount = if (apps.size >= 9) 5 else if (apps.size >= 6) 4 else 0
    val room = bottom - top - fixed - if (dockCount > 0) dockHeight else 0.dp
    val rows = (room / (cellHeight + point * 6)).toInt().coerceIn(1, 4)
        .coerceAtMost((apps.size - dockCount + 3) / 4).coerceAtLeast(1)
    val spare = ((room - cellHeight * rows) / (rows + 3)).coerceIn(point * 2, point * 26)

    val firstTop = top + headerHeight + spare
    val secondTop = firstTop + areaHeight + gap
    val dotsTop = secondTop + areaHeight + point * 9
    val appsTop = dotsTop + point * 5 + spare
    val dockTop = bottom - dockHeight

    var touched by remember { mutableStateOf(0) }
    val current by rememberUpdatedState(host)

    // the screen behind the sheets, only needed while one is open
    val backdrop = rememberGraphicsLayer()
    CompositionLocalProvider(LocalPoint provides point, LocalBackdrop provides backdrop) {
        Box(
            Modifier
                .fillMaxSize()
                .then(if (sheet.isAnyOpen) Modifier.asBackdrop(backdrop) else Modifier)
                .graphicsLayer {
                    translationX = shift.x
                    translationY = shift.y
                    // a little larger, so that no edge shows when it moves
                    scaleX = 1.012f
                    scaleY = 1.012f
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            touched++
                        }
                    }
                }
                .pointerInput(Unit) { detectTapGestures(onLongPress = { sheet.isMenuOpen = true }) }
                .pointerInput(Unit) {
                    var way = 0f
                    detectVerticalDragGestures(onDragStart = { way = 0f }) { _, by ->
                        way += by
                        if (way < -70.dp.toPx()) sheet.areAppsOpen = true
                    }
                }
        ) {
            if (wallpaper != null) Canvas(Modifier.fillMaxSize()) {
                drawImage(wallpaper.image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                // the clock and the status bar have to be readable on a pale sky too
                drawRect(
                    Brush.verticalGradient(
                        0f to Color(0x8A202632), 0.55f to Color(0x4D202632), 1f to Color.Transparent,
                        endY = (firstTop + areaHeight * 0.3f).toPx()
                    )
                )
            }
            Clock(time, Modifier.offset(y = top).fillMaxWidth().height(headerHeight))

            val radius = with(density) { (point * WIDGET_RADIUS).toPx() }
            for (y in listOf(firstTop, secondTop)) Box(Modifier.offset(left, y)) {
                Glass(rememberGlass(wallpaper, left, y, areaWidth, areaHeight, radius, point), areaWidth, areaHeight, radius) {}
            }
            val pages = state.widgets.chunked(2)
            if (pages.isNotEmpty()) {
                val pager = rememberPagerState(pages.size * 500 + firstPage) { pages.size * 1000 }
                val calm = turnsPages && look != HubLook.DARK && !sheet.isAnyOpen
                LaunchedEffect(touched, calm, pages.size) {
                    if (!calm || pages.size < 2) return@LaunchedEffect
                    delay(STILL_AFTER)
                    while (true) {
                        pager.animateScrollToPage(pager.currentPage + 1, animationSpec = tween(900))
                        delay(PAGE_STAYS)
                    }
                }
                HorizontalPager(
                    pager, Modifier.offset(y = firstTop).fillMaxWidth().height(areaHeight * 2 + gap),
                    beyondViewportPageCount = 0
                ) { page ->
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val away = abs(pager.currentPage - page + pager.currentPageOffsetFraction)
                            alpha = (1 - away * 1.7f).coerceIn(0f, 1f)
                        }
                    ) {
                        pages[page % pages.size].forEachIndexed { i, kind ->
                            Box(Modifier.offset(left, (areaHeight + gap) * i).size(areaWidth, areaHeight)) {
                                HubWidget(kind, state, time.letters, cover, host) { sheet.light = it }
                            }
                        }
                    }
                }
                Dots(pages.size, pager.currentPage % pages.size, Modifier.offset(y = dotsTop).fillMaxWidth())
            }

            val grid = apps.dropLast(dockCount).chunked(rows * 4)
            val appPager = rememberPagerState { grid.size }
            HorizontalPager(
                appPager, Modifier.offset(y = appsTop).fillMaxWidth().height((cellHeight + spare) * rows)
            ) { page ->
                Column(Modifier.fillMaxSize().padding(horizontal = left - point * 4)) {
                    for (row in grid[page].chunked(4)) {
                        Row(Modifier.fillMaxWidth().height(cellHeight + spare)) {
                            for (app in row) AppCell(app, 60f, Modifier.weight(1f), true, { sheet.app = it }) { current.launch(it) }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (dockCount > 0) {
                val dockRadius = with(density) { (point * 31).toPx() }
                Box(Modifier.offset(left, dockTop)) {
                    Glass(rememberGlass(wallpaper, left, dockTop, areaWidth, dockHeight, dockRadius, point), areaWidth, dockHeight, dockRadius) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = point * 6),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            for (app in apps.takeLast(dockCount))
                                AppCell(app, 57f, Modifier.weight(1f), false, { sheet.app = it }) { current.launch(it) }
                        }
                    }
                }
            }
            val dim by animateFloatAsState(if (look == HubLook.DIM) 0.42f else 0f, tween(1500))
            if (dim > 0) Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black.copy(alpha = dim)) }
        }

        AnimatedVisibility(
            sheet.areAppsOpen, enter = fadeIn(tween(200)) + slideInVertically { it / 8 },
            exit = fadeOut(tween(180)) + slideOutVertically { it / 8 }
        ) {
            AllApps(allApps, insets, { sheet.app = it }, { sheet.areAppsOpen = false }) {
                sheet.close()
                host.launch(it)
            }
        }
        val light = sheet.light?.let { open -> state.things.find { it.id == open.id } }
        AnimatedVisibility(light != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(160))) {
            val shown = remember { mutableStateOf(light) }.apply { if (light != null) value = light }.value
            if (shown != null) LightSheet(shown, host) { sheet.light = null }
        }
        val app = sheet.app
        AnimatedVisibility(app != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
            val shown = remember { mutableStateOf(app) }.apply { if (app != null) value = app }.value ?: return@AnimatedVisibility
            val isOnHome = apps.any { it.key == shown.key }
            Sheet({ sheet.app = null }) {
                Icon(shown, point * 64)
                Spacer(Modifier.height(10.dp))
                Words(shown.label, 20f)
                Spacer(Modifier.height(18.dp))
                MenuLine(if (isOnHome) "Remove from the home screen" else "Put on the home screen") {
                    sheet.app = null
                    host.place(shown, !isOnHome)
                }
                MenuLine("App info") {
                    sheet.close()
                    host.about(shown)
                }
            }
        }
        AnimatedVisibility(sheet.isMenuOpen, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
            Sheet({ sheet.isMenuOpen = false }) {
                for (option in options) MenuLine(option.title, option.note, option.isOn) {
                    if (option.isOn == null) sheet.isMenuOpen = false
                    option.onClick()
                }
            }
        }
        AnimatedVisibility(look == HubLook.DARK, enter = fadeIn(tween(1500)), exit = fadeOut(tween(350))) {
            DarkClock(time, shift)
        }
    }
}

/** What is open on top of the home screen. */
class HubSheet {
    var areAppsOpen by mutableStateOf(false)
    var isMenuOpen by mutableStateOf(false)
    var light by mutableStateOf<HubThing?>(null)
    var app by mutableStateOf<HubApp?>(null)
    val isAnyOpen get() = areAppsOpen || isMenuOpen || light != null || app != null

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
                )
            }
        }
    }.value
}

@Composable
private fun Clock(time: HubTime, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val fonts = LocalHubFonts.current
    val point = LocalPoint.current
    Canvas(modifier) {
        val k = point.toPx()
        val date = measurer.measure(
            time.date, TextStyle(
                Color.White.copy(alpha = 0.92f), (17 * k).toSp(), FontWeight.Bold,
                fontFamily = fonts.display, shadow = labelShadow
            )
        )
        drawText(date, topLeft = Offset((size.width - date.size.width) / 2, 2 * k))
        val style = TextStyle(
            fontSize = (97 * k).toSp(), fontWeight = FontWeight.Bold, fontFamily = fonts.display,
            letterSpacing = (-2.6f * k).toSp()
        )
        val digits = measurer.measure(time.time, style)
        // the middle of the digits, whatever the font leaves around them
        val at = Offset((size.width - digits.size.width) / 2, 101 * k - digits.firstBaseline)
        drawText(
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
                0f to Color.White, 0.5f to Color.White.copy(alpha = 0.25f), 1f to Color.White.copy(alpha = 0.9f),
                startY = at.y + 26 * k, endY = at.y + 104 * k
            ), at, shadow = Shadow.None, drawStyle = Stroke(1.1f * k)
        )
    }
}

@Composable
private fun Dots(count: Int, current: Int, modifier: Modifier) {
    val point = LocalPoint.current
    if (count > 1) Canvas(modifier.height(point * 5)) {
        val step = 12 * point.toPx()
        for (i in 0 until count) drawCircle(
            Color.White.copy(alpha = if (i == current) 0.95f else 0.38f), size.height / 2,
            Offset(size.width / 2 + (i - (count - 1) / 2f) * step, size.height / 2)
        )
    }
}

/** An app's picture in the shape of the icons, with a thin line of light on its edge. */
@Composable
private fun Icon(app: HubApp, side: Dp) = Canvas(Modifier.size(side)) {
    val outline = smoothCorners(size, size.width * ICON_RADIUS)
    clipPath(outline) {
        drawImage(app.icon, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1))
        drawRect(
            Brush.verticalGradient(0f to Color.White.copy(alpha = 0.09f), 0.7f to Color.Transparent)
        )
        drawPath(
            outline, Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.42f), 0.14f to Color.White.copy(alpha = 0.12f),
                0.86f to Color.White.copy(alpha = 0.12f), 1f to Color.White.copy(alpha = 0.26f)
            ), style = Stroke(1.5.dp.toPx())
        )
    }
}

@Composable
private fun AppCell(
    app: HubApp, side: Float, modifier: Modifier, hasLabel: Boolean, onLong: (HubApp) -> Unit,
    onClick: (HubApp) -> Unit
) {
    val point = LocalPoint.current
    Column(
        modifier.press(app.label, onLong = { onLong(app) }) { onClick(app) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(app, point * side)
        if (hasLabel) Words(
            app.label, 12f * point.value, Modifier.padding(top = point * 5, start = 2.dp, end = 2.dp),
            align = TextAlign.Center, style = TextStyle(shadow = labelShadow)
        )
    }
}

@Composable
private fun MenuLine(title: String, note: String = "", isOn: Boolean? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(title, onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Words(title, 17f, lines = 2)
            if (note.isNotEmpty()) Words(note, 13f, Modifier.padding(top = 3.dp), secondary, lines = 3)
        }
        if (isOn != null) {
            val at by animateFloatAsState(if (isOn) 1f else 0f, tween(180))
            Canvas(Modifier.padding(start = 14.dp).size(51.dp, 31.dp)) {
                val round = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(androidx.compose.ui.graphics.lerp(Color(0xFF39393D), Color(0xFF30D158), at), cornerRadius = round)
                val r = size.height / 2 - 2.dp.toPx()
                drawCircle(
                    Color.White, r,
                    Offset(size.height / 2 + (size.width - size.height) * at, size.height / 2)
                )
            }
        }
    }
}

@Composable
private fun AllApps(
    apps: List<HubApp>, insets: PaddingValues, onLong: (HubApp) -> Unit, onClose: () -> Unit,
    onClick: (HubApp) -> Unit
) {
    var words by remember { mutableStateOf("") }
    val shown = remember(apps, words) {
        apps.filter { it.label.contains(words.trim(), ignoreCase = true) }
    }
    Column(
        Modifier
            .fillMaxSize()
            .softBackdrop(Color(0x99090C14), Color(0xE60B0D12))
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .padding(top = insets.calculateTopPadding() + 12.dp)
            .padding(horizontal = 14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(46.dp).background(Color.White.copy(alpha = 0.12f), SmoothShape(40f))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(Modifier.size(20.dp)) { drawArt("search", center, size.width, secondary, line = 2f) }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (words.isEmpty()) Words("Search", 16f, color = secondary)
                BasicTextField(
                    words, { words = it }, Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(
                        Color.White, 16.sp, FontWeight.Bold, fontFamily = LocalHubFonts.current.text
                    ),
                    cursorBrush = SolidColor(Color.White)
                )
            }
        }
        LazyVerticalGrid(
            GridCells.Fixed(4), Modifier.weight(1f).padding(top = 14.dp),
            contentPadding = PaddingValues(bottom = insets.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(shown, key = { it.key }) { AppCell(it, 60f, Modifier, true, onLong, onClick) }
        }
    }
}

/** At night and while a film runs: black, with a faint clock that wanders a little. */
@Composable
private fun DarkClock(time: HubTime, shift: Offset) {
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        Column(
            Modifier.graphicsLayer {
                translationX = shift.x * 6
                translationY = shift.y * 14
            },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Words(time.date, 17f, color = Color(0xFF55565B))
            Words(time.time, 104f, color = Color(0xFF6A6B70))
        }
    }
}
