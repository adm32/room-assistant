package com.example.ava.hub.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

@Immutable
class HubApp(
    val key: String, val label: String, val icon: ImageBitmap,
    /** Its icon in a single colour, if it has one. */
    val sign: ImageBitmap? = null
) {
    private val tiles = ConcurrentHashMap<Int, ImageBitmap>()

    internal fun tileOf(side: Int): ImageBitmap? = tiles[side]

    /** The icon as it is shown, [side] pixels large. Drawing a finished picture is what makes scrolling smooth. */
    internal fun makeTile(side: Int, density: Density): ImageBitmap = tiles.getOrPut(side) {
        ImageBitmap(side, side).also { tile ->
            val size = Size(side.toFloat(), side.toFloat())
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(tile), size) { drawIcon(icon) }
            tile.prepareToDraw()
        }
    }
}

/** An app's picture in the shape of the icons, with a thin line of light on its edge. Needs an empty place to draw on. */
private fun DrawScope.drawIcon(icon: ImageBitmap) {
    val outline = smoothCorners(size, size.width * ICON_RADIUS)
    drawPath(outline, Color.Black)
    drawImage(icon, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), blendMode = BlendMode.SrcIn)
    drawRect(
        Brush.verticalGradient(0f to Color.White.copy(alpha = 0.09f), 0.7f to Color.Transparent), blendMode = BlendMode.SrcAtop
    )
    drawPath(
        outline, Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.42f), 0.14f to Color.White.copy(alpha = 0.12f),
            0.86f to Color.White.copy(alpha = 0.12f), 1f to Color.White.copy(alpha = 0.26f)
        ), style = Stroke(1.5.dp.toPx()), blendMode = BlendMode.SrcAtop
    )
}

@Composable
internal fun Icon(app: HubApp, side: Dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val pixels = with(density) { side.toPx() }.roundToInt()
    val tile = app.tileOf(pixels) ?: produceState<ImageBitmap?>(null, app, pixels) {
        value = withContext(Dispatchers.Default) { app.makeTile(pixels, density) }
    }.value
    Canvas(modifier.size(side)) { if (tile != null) drawImage(tile) }
}

/** An app with its name. Tells where its icon is when it is tapped or held. */
@Composable
internal fun AppCell(
    app: HubApp, side: Float, modifier: Modifier, labelStyle: TextStyle?, onHold: (HubApp, Rect) -> Unit,
    onOpen: (HubApp, Rect) -> Unit
) {
    val point = LocalPoint.current
    val place = remember { Place() }
    Column(
        modifier.press(app.label, onLong = { onHold(app, place.area) }) { onOpen(app, place.area) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(app, point * side, Modifier.onPlaced { place.of = it })
        if (labelStyle != null) Words(
            app.label, 12f * point.value, Modifier.padding(top = point * 5, start = 2.dp, end = 2.dp),
            align = TextAlign.Center, style = labelStyle
        )
    }
}

/** Where something is on the screen right now, without anybody having to follow it there. */
private class Place {
    var of: LayoutCoordinates? = null
    val area get() = of?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero
}
