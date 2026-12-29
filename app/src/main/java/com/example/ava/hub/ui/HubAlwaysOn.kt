package com.example.ava.hub.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
    /** What is left free below the dock. On a locked phone it says there how to get in. */
    val below = maxOf(insets.calculateBottomPadding() + point * 4, point * 20)
    private val bottom = maxHeight - below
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
 * The home screen as thin lines on black, for when the screen is turned off. Black costs an OLED screen
 * nothing, and a new picture is only drawn once per minute. [widgets] are the two of this page.
 */
@Composable
internal fun Lines(
    state: State<HubState>, time: HubTime, apps: List<HubApp>, cover: ImageBitmap?, places: HubPlaces, widgets: List<String>,
    modifier: Modifier
) = CompositionLocalProvider(LocalIsOutline provides true) {
    val point = places.point
    Box(modifier.fillMaxSize()) {
        Clock(time, Modifier.offset(y = places.top).fillMaxWidth().height(places.headerHeight))
        for (y in listOf(places.firstTop, places.secondTop).take(widgets.size))
            Box(Modifier.offset(places.left, y).size(places.areaWidth, places.areaHeight)) { Outline(point * WIDGET_RADIUS) }
        AnimatedContent(widgets, transitionSpec = { fadeIn(tween(900, 300)) togetherWith fadeOut(tween(500)) using null }) { shown ->
            Box(Modifier.fillMaxSize()) {
                shown.forEachIndexed { i, kind ->
                    Box(Modifier.offset(places.left, if (i == 0) places.firstTop else places.secondTop).size(places.areaWidth, places.areaHeight)) {
                        HubWidget(kind, state, time.letters, cover, object : HubActions {}) {}
                    }
                }
            }
        }
        Column(Modifier.offset(y = places.appsTop).fillMaxWidth().padding(horizontal = places.left - point * 4)) {
            for (row in apps.dropLast(places.dockCount).take(places.rows * 4).chunked(4)) Row(Modifier.fillMaxWidth().height(places.cellHeight + places.spare)) {
                for (app in row) Box(Modifier.weight(1f), Alignment.TopCenter) { AppOutline(app, point * 60) }
                repeat(4 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
        if (places.dockCount > 0) Box(Modifier.offset(places.left, places.dockTop).size(places.areaWidth, places.dockHeight)) {
            Outline(point * 31)
            Row(Modifier.fillMaxSize().padding(horizontal = point * 6), verticalAlignment = Alignment.CenterVertically) {
                for (app in apps.takeLast(places.dockCount)) Box(Modifier.weight(1f), Alignment.Center) { AppOutline(app, point * 57) }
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
