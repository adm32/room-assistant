package com.example.ava.hub.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import kotlin.math.roundToInt

private val MENU_WIDTH = 256.dp
private val EDGE = 16.dp
private val panel = Color(0xC4282B33)
private val panelEdge = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.08f)))

/** What can be done with an app. Its icon stays where it is, [at], and everything else gets blurred. */
@Composable
internal fun AppMenu(app: HubApp?, at: Rect, onHome: List<HubApp>, host: HubHost, insets: PaddingValues, onClose: () -> Unit) {
    val rise = rememberPull()
    LaunchedEffect(app) { rise.go(app != null) }
    val isSeen by remember { derivedStateOf { rise.at > 0f } }
    val last = remember { mutableStateOf(app to at) }
    if (app != null && last.value.first !== app) last.value = app to at
    if (app == null && !isSeen) return
    val (held, place) = last.value
    if (held == null) return
    val close by rememberUpdatedState(onClose)
    val shortcuts = remember(held) { host.shortcuts(held) }
    val isOnHome = remember(held) { onHome.any { it.key == held.key } }

    Box(
        Modifier.fillMaxSize().softBackdrop(Color(0x59080A10), Color(0xE60B0D12)) { rise.at.coerceAtMost(1f) }
            .pointerInput(Unit) { detectTapGestures { close() } }
    ) {
        val side = LocalPoint.current * 60
        Icon(
            held, side,
            Modifier.offset { IntOffset((place.center.x - side.toPx() / 2).roundToInt(), (place.center.y - side.toPx() / 2).roundToInt()) }
                .graphicsLayer {
                    scaleX = mix(1f, 1.1f, rise.at)
                    scaleY = scaleX
                }
        )
        Column(
            Modifier
                .layout { measurable, constraints ->
                    val edge = EDGE.roundToPx()
                    val menu = measurable.measure(constraints.copy(minWidth = MENU_WIDTH.roundToPx(), maxWidth = MENU_WIDTH.roundToPx(), minHeight = 0))
                    val isBelow = place.center.y < constraints.maxHeight * 0.55f
                    val wished = if (place.center.x < constraints.maxWidth / 2f) place.left else place.right - menu.width
                    val x = wished.roundToInt().coerceIn(edge, (constraints.maxWidth - menu.width - edge).coerceAtLeast(edge))
                    val top = insets.calculateTopPadding().roundToPx() + edge
                    val y = (if (isBelow) place.bottom + edge else place.top - edge - menu.height).roundToInt().coerceAtLeast(top)
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        menu.placeWithLayer(x, y) {
                            transformOrigin = TransformOrigin((place.center.x - x) / menu.width, if (isBelow) 0f else 1f)
                            scaleX = mix(0.35f, 1f, rise.at)
                            scaleY = scaleX
                            alpha = smooth(0f, 0.55f, rise.at)
                        }
                    }
                }
                .background(panel, SmoothShape(with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }))
                .border(1.dp, panelEdge, SmoothShape(with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(vertical = 7.dp)
        ) {
            for (shortcut in shortcuts) Choice(shortcut.label, "arrow") {
                close()
                shortcut.onClick()
            }
            if (shortcuts.isNotEmpty()) Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
            Choice(if (isOnHome) "Remove from the home screen" else "Put on the home screen", if (isOnHome) "minus" else "plus") {
                close()
                host.place(held, !isOnHome)
            }
            Choice("App info", "info") {
                close()
                host.about(held)
            }
        }
    }
}

@Composable
private fun Choice(title: String, art: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().tap(title, onClick).padding(start = 18.dp, end = 14.dp, top = 11.dp, bottom = 11.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Words(title, 15f, Modifier.weight(1f), lines = 2)
    Canvas(Modifier.padding(start = 10.dp).size(19.dp)) { drawArt(art, center, size.width, Color.White.copy(alpha = 0.8f), line = 1.9f) }
}

@Composable
internal fun MenuLine(title: String, note: String = "", isOn: Boolean? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(title, onClick).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Words(title, 17f, lines = 2)
            if (note.isNotEmpty()) Words(note, 13f, Modifier.padding(top = 3.dp), secondary, lines = 3)
        }
        if (isOn != null) {
            val at = animateFloatAsState(if (isOn) 1f else 0f, swing(0.32f, 0.8f))
            Canvas(Modifier.padding(start = 14.dp).size(51.dp, 31.dp)) {
                drawRoundRect(
                    lerp(Color(0x38FFFFFF), Color(0xFF30D158), at.value.coerceIn(0f, 1f)), cornerRadius = CornerRadius(size.height / 2)
                )
                val r = size.height / 2 - 2.dp.toPx()
                drawCircle(Color.White, r, Offset(size.height / 2 + (size.width - size.height) * at.value, size.height / 2))
            }
        } else Canvas(Modifier.padding(start = 14.dp).size(16.dp)) { drawArt("open", center, size.width, secondary, line = 2.4f) }
    }
}
