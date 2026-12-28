package com.example.ava.hub.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ava.hub.HubState

/** The widgets are drawn with thin lines instead of areas. */
internal val LocalIsOutline = staticCompositionLocalOf { false }

/** Where the parts of the home screen are. The always-on display has them in the same places. */
internal class HubPlaces(val maxWidth: Dp, maxHeight: Dp, insets: PaddingValues, appCount: Int, hasIsland: Boolean) {
    val point = ((maxWidth - 32.dp) / WIDGET_WIDTH).coerceAtMost(1.3.dp)
    val areaWidth = point * WIDGET_WIDTH
    val areaHeight = point * WIDGET_HEIGHT
    val left = (maxWidth - areaWidth) / 2
    val gap = point * 12
    val top = maxOf(insets.calculateTopPadding(), if (hasIsland) 41.dp else 0.dp) + point * 6
    private val bottom = maxHeight - maxOf(insets.calculateBottomPadding() + point * 4, point * 14)
    val dockHeight = point * 84
    val cellHeight = point * 82
    val headerHeight = point * 108
    val dockCount = if (appCount >= 9) 5 else if (appCount >= 6) 4 else 0

    // what is left over is shared between the parts
    private val fixed = headerHeight + areaHeight * 2 + gap + point * 14
    private val room = bottom - top - fixed - if (dockCount > 0) dockHeight else 0.dp
    val rows = (room / (cellHeight + point * 6)).toInt().coerceIn(1, 4)
        .coerceAtMost((appCount - dockCount + 3) / 4).coerceAtLeast(1)
    val spare = ((room - cellHeight * rows) / (rows + 3)).coerceIn(point * 2, point * 26)

    val firstTop = top + headerHeight + spare
    val secondTop = firstTop + areaHeight + gap
    val dotsTop = secondTop + areaHeight + point * 9
    val appsTop = dotsTop + point * 5 + spare
    val dockTop = bottom - dockHeight
}

private val line = Color.White.copy(alpha = 0.3f)
private val gray = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/**
 * The home screen as thin lines on black, for when the screen is turned off. Black costs an OLED
 * screen nothing, and a new picture is only drawn once per minute. It moves around by [shift], so that
 * nothing burns in. With [hasOnlyClock] it is as dark as it can be, for the night and for a film.
 */
@Composable
fun AlwaysOnScreen(
    state: HubState,
    time: HubTime,
    apps: List<HubApp>,
    cover: ImageBitmap? = null,
    insets: PaddingValues = PaddingValues(),
    shift: Offset = Offset.Zero,
    page: Int = 0,
    hasIsland: Boolean = false,
    hasOnlyClock: Boolean = false
) = BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
    if (hasOnlyClock) return@BoxWithConstraints DarkClock(time, shift)
    val places = HubPlaces(maxWidth, maxHeight, insets, apps.size, hasIsland)
    CompositionLocalProvider(LocalPoint provides places.point, LocalIsOutline provides true) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationX = shift.x * 2
                translationY = shift.y * 2
                alpha = 0.8f
            }
        ) {
            with(places) {
                Clock(time, Modifier.offset(y = top).fillMaxWidth().height(headerHeight))
                val pages = state.widgets.chunked(2)
                if (pages.isNotEmpty()) pages[page.mod(pages.size)].forEachIndexed { i, kind ->
                    Box(Modifier.offset(left, if (i == 0) firstTop else secondTop).size(areaWidth, areaHeight)) {
                        Outline(point * WIDGET_RADIUS)
                        HubWidget(kind, state, time.letters, cover, object : HubActions {}) {}
                    }
                }
                Column(Modifier.offset(y = appsTop).fillMaxWidth().padding(horizontal = left - point * 4)) {
                    for (row in apps.dropLast(dockCount).take(rows * 4).chunked(4)) Row(Modifier.fillMaxWidth().height(cellHeight + spare)) {
                        for (app in row) Box(Modifier.weight(1f), Alignment.TopCenter) { AppOutline(app, point * 60) }
                        repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
                if (dockCount > 0) Box(Modifier.offset(left, dockTop).size(areaWidth, dockHeight)) {
                    Outline(point * 31)
                    Row(Modifier.fillMaxSize().padding(horizontal = point * 6), verticalAlignment = Alignment.CenterVertically) {
                        for (app in apps.takeLast(dockCount)) Box(Modifier.weight(1f), Alignment.Center) { AppOutline(app, point * 57) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Outline(radius: Dp) = Canvas(Modifier.fillMaxSize()) {
    drawPath(smoothCorners(size, radius.toPx()), line, style = Stroke(1.dp.toPx()))
}

@Composable
private fun AppOutline(app: HubApp, side: Dp) = Canvas(Modifier.size(side)) {
    val outline = smoothCorners(size, size.width * ICON_RADIUS)
    val whole = IntSize(size.width.toInt() + 1, size.height.toInt() + 1)
    clipPath(outline) {
        if (app.sign != null) drawImage(app.sign, dstSize = whole, alpha = 0.85f, colorFilter = ColorFilter.tint(Color.White))
        else drawImage(app.icon, dstSize = whole, alpha = 0.4f, colorFilter = gray)
    }
    drawPath(outline, line, style = Stroke(1.dp.toPx()))
}
