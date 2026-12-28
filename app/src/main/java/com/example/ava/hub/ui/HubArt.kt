package com.example.ava.hub.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

private val solid = Color(0xFFE3E5E8)
private val glass = Color.White.copy(alpha = 0.2f)
private val dark = Color(0xFF161F2D)

private val paths = mutableMapOf<String, Path>()
private fun path(data: String) =
    paths.getOrPut(data) { PathParser().parsePathString(data).toPath() }

/** The drawings inside the rings and tiles. Devices are drawn on 46 by 46 points, the rest on 24. */
fun DrawScope.drawArt(
    name: String,
    center: Offset,
    size: Float,
    stroke: Color = solid,
    fill: Color = glass,
    dots: Color = dark,
    line: Float = 1.15f
) {
    val isDevice = name in deviceArts
    val scale = size / if (isDevice) 46f else 24f
    withTransform({
        translate(center.x - size / 2, center.y - size / 2)
        scale(scale, scale, Offset.Zero)
        if (isDevice) translate(0f, -1.2f)
    }) {
        if (isDevice) device(name) else sign(name, stroke, fill, dots, line)
    }
}

/** An icon for a page that can be opened like an app. */
fun makeLinkIcon(size: Int = 192): ImageBitmap = ImageBitmap(size, size).also { image ->
    val square = Size(size.toFloat(), size.toFloat())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), square) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF4AA3FF), Color(0xFF1F62F0))))
        drawArt("mouse", center, size * 0.92f)
    }
}

private val deviceArts = setOf(
    "iphone", "android", "tablet", "laptop", "watch", "buds", "case", "mouse", "keyboard",
    "controller", "battery"
)

private fun pen(width: Float) =
    Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.box(x: Float, y: Float, w: Float, h: Float, radius: Float) {
    drawRoundRect(glass, Offset(x, y), Size(w, h), CornerRadius(radius))
    drawRoundRect(solid, Offset(x, y), Size(w, h), CornerRadius(radius), Stroke(1.4f))
}

private fun DrawScope.device(name: String) {
    when (name) {
        "laptop" -> {
            box(10.8f, 15.7f, 24.2f, 16.2f, 2f)
            drawPath(path("M19.8 16h6v.6a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1ZM7.6 31.2h30.7a1.15 1.15 0 0 1 0 2.3H7.6a1.15 1.15 0 0 1 0-2.3Z"), solid)
        }

        "iphone" -> {
            box(16.2f, 11.2f, 13.6f, 26f, 4.3f)
            drawPath(path("M21 13.9h4a1.05 1.05 0 0 1 0 2.1h-4a1.05 1.05 0 0 1 0-2.1ZM20.9 34.1h4.2a.45.45 0 0 1 0 .9h-4.2a.45.45 0 0 1 0-.9Z"), solid)
            drawPath(path("M14.6 17.4h.7v3.4h-.7ZM30.7 18.6h.7v5h-.7Z"), solid)
        }

        "android" -> {
            box(16f, 11.2f, 14f, 26f, 2.4f)
            drawCircle(solid, 1.05f, Offset(23f, 14.6f))
            drawPath(path("M19.8 33.2l-1.2.9 1.2.9ZM26.4 33.3h1.6v1.6h-1.6Z"), solid, style = pen(0.8f))
            drawCircle(solid, 0.9f, Offset(23f, 34.1f), style = Stroke(0.8f))
            drawPath(path("M30.7 17.4h.7v6h-.7Z"), solid)
        }

        "keyboard" -> {
            box(8.5f, 16.5f, 29f, 15.5f, 3f)
            for (y in listOf(20.8f, 24.4f))
                for (x in listOf(12.8f, 17f, 21.2f, 25.4f, 29.6f, 33.2f))
                    drawCircle(solid, 0.85f, Offset(x, y))
            drawPath(path("M17.5 28.2h11"), solid, style = pen(1.7f))
        }

        "controller" -> {
            val body = path("M16.4 16.2h13.2c3.2 0 4.9 2 5.6 5l1.7 7.6c.6 2.9-.8 4.7-2.8 4.7-1.6 0-2.6-1-3.6-2.5l-1.6-2.4H17.1L15.5 31c-1 1.5-2 2.5-3.6 2.5-2 0-3.4-1.8-2.8-4.7l1.7-7.6c.7-3 2.400-5 5.600-5Z")
            drawPath(body, glass)
            drawPath(body, solid, style = Stroke(1.4f))
            drawPath(path("M17 20.3v4M15 22.3h4"), solid, style = pen(1.3f))
            drawCircle(solid, 1.05f, Offset(27.6f, 20.8f))
            drawCircle(solid, 1.05f, Offset(30.2f, 23.4f))
        }

        "tablet" -> {
            box(13.2f, 11.7f, 19.6f, 25f, 2.8f)
            drawPath(path("M20.5 33.2h5a.55.55 0 0 1 0 1.1h-5a.55.55 0 0 1 0-1.1Z"), solid)
        }

        "watch" -> {
            drawPath(path("M18.5 17l1-5h7l1 5ZM18.5 31.4l1 5h7l1-5Z"), solid)
            box(16.2f, 16.7f, 13.6f, 15f, 4f)
        }

        "case" -> drawPath(path("M15.9 14.4h14.2a6 6 0 0 1 6 6v.7h-7.3a1.2 1.2 0 0 0-1.2-1.1h-9.2a1.2 1.2 0 0 0-1.2 1.1H9.9v-.7a6 6 0 0 1 6-6ZM9.9 21.9h7.3a1.2 1.2 0 0 0 1.2 1.1h9.2a1.2 1.2 0 0 0 1.2-1.1h7.3v6.7a6 6 0 0 1-6 6H15.9a6 6 0 0 1-6-6Z"), solid)

        "buds" -> {
            bud()
            scale(-1f, 1f, Offset(22.9f, 0f)) { bud() }
        }

        "mouse" -> drawPath(path("M23.5 11.5c4.7 0 6.6 2.3 6.8 6.5.2 4.3.2 8.7 0 13-.2 4.2-2.1 6.5-6.8 6.5s-6.6-2.3-6.8-6.5c-.2-4.3-.2-8.7 0-13 .2-4.2 2.1-6.5 6.8-6.5Z"), solid)

        else -> {
            box(11f, 18f, 21f, 12.5f, 3.6f)
            drawPath(path("M34 22.3h1.2a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1H34ZM14 21h9v6.5h-9Z"), solid)
        }
    }
}

private fun DrawScope.bud() {
    drawPath(path("M13.9 25.5h3.2v8.3a1.2 1.2 0 0 1-1.2 1.2h-.8a1.2 1.2 0 0 1-1.2-1.2Z"), solid)
    drawCircle(solid, 5.3f, Offset(15.9f, 20f))
    drawCircle(Color(0xFF757C87), 4.3f, Offset(10.6f, 23.4f))
}

private fun DrawScope.sign(name: String, stroke: Color, fill: Color, dots: Color, line: Float) {
    val pen = pen(line)
    fun both(data: String) {
        drawPath(path(data), fill)
        drawPath(path(data), stroke, style = pen)
    }

    fun box(x: Float, y: Float, w: Float, h: Float, radius: Float) {
        drawRoundRect(fill, Offset(x, y), Size(w, h), CornerRadius(radius), Fill)
        drawRoundRect(stroke, Offset(x, y), Size(w, h), CornerRadius(radius), pen)
    }

    fun lines(data: String) = drawPath(path(data), stroke, style = pen)
    when (name) {
        "chip" -> box(5f, 5f, 14f, 14f, 3.4f)
        "memory" -> {
            box(3f, 7f, 18f, 10f, 2.2f)
            lines("M7.5 10.5v3M12 10.5v3M16.5 10.5v3")
        }

        "card" -> {
            box(3f, 7f, 18f, 10f, 2.2f)
            drawCircle(fill, 2.2f, Offset(14.5f, 12f))
            drawCircle(stroke, 2.2f, Offset(14.5f, 12f), style = pen)
            lines("M7 10.5v3")
        }

        "heat" -> {
            both("M14.5 13.6V5.5a2.5 2.5 0 0 0-5 0v8.1a4.5 4.5 0 1 0 5 0Z")
            lines("M12 9v8")
        }

        "drive" -> {
            box(4f, 3.5f, 16f, 17f, 3f)
            lines("M4 14.5h16M16.5 17.5h.01")
        }

        "light" -> {
            both("M12 3a6 6 0 0 0-3.6 10.8c.6.5 1 1.2 1 2v.2h5.2v-.2c0-.8.4-1.5 1-2A6 6 0 0 0 12 3Z")
            lines("M9 17.5h6M10 21h4")
        }

        "plug" -> {
            both("M5.5 8h13v3a6.500 6.500 0 0 1-13 0Z")
            lines("M8 3v5M16 3v5M12 17.5V21")
        }

        "screen" -> {
            box(2.5f, 4f, 19f, 12.5f, 2.2f)
            lines("M9 20.5h6M12 16.5v4")
        }

        "strip" -> {
            drawRoundRect(stroke, Offset(1.8f, 4.6f), Size(20.4f, 7f), CornerRadius(3.5f))
            for (x in listOf(6f, 10f, 14f, 18f)) drawCircle(dots, 1.25f, Offset(x, 8.1f))
            drawPath(path("M12 15v4.6M7.6 15l-1 4.2M16.4 15l1 4.2M3.9 14.6l-1.6 3.2M20.1 14.6l1.6 3.2"), stroke, style = pen(1.7f))
        }

        "net" -> lines("M8 19V6M4.5 9.5 8 6l3.5 3.5M16 5v13M12.5 14.5 16 18l3.5-3.5")
        "watt" -> both("M13 3 6 13.5h5L10.5 21 18 10.2h-5.2Z")
        "bolt" -> {
            drawPath(path("M13.5 2 5 13.5h5.5L9.5 22 19 9.8h-6Z"), Color(0xFF121824), style = pen(5f))
            drawPath(path("M13.5 2 5 13.5h5.5L9.5 22 19 9.8h-6Z"), Color.White)
        }

        "note" -> {
            lines("M9 18V5.5l10.500-2V16M9 9l10.500-2")
            drawCircle(stroke, 2.6f, Offset(6.4f, 18f), style = pen)
            drawCircle(stroke, 2.6f, Offset(16.900f, 16f), style = pen)
        }

        "play" -> drawPath(path("M7.500 4.700c0-1 1-1.600 1.900-1.100l11 6.900c.8.500.8 1.600 0 2.100l-11 6.900c-.9.500-1.900-.1-1.900-1.100Z"), stroke)
        "pause" -> {
            drawRoundRect(stroke, Offset(5.5f, 4f), Size(4.6f, 16f), CornerRadius(1.7f))
            drawRoundRect(stroke, Offset(13.9f, 4f), Size(4.6f, 16f), CornerRadius(1.7f))
        }

        "next" -> {
            drawPath(path("M4 6c0-.9 1-1.400 1.700-.9l8.600 5.900c.7.500.7 1.500 0 2l-8.600 5.900C5 19.400 4 18.900 4 18Z"), stroke)
            drawRoundRect(stroke, Offset(17f, 5f), Size(2.8f, 14f), CornerRadius(1.3f))
        }

        "previous" -> scale(-1f, 1f, Offset(12f, 0f)) { sign("next", stroke, fill, dots, line) }
        "search" -> {
            drawCircle(stroke, 6.5f, Offset(10.5f, 10.5f), style = pen)
            lines("M15.500 15.500 20.500 20.500")
        }

        "clock" -> lines("M12 7v5.300l3.300 2")
        "muted" -> {
            lines("M9 6a3 3 0 0 1 6 0v5M15 14.200a3 3 0 0 1-6-1.700V9M18.500 11.500a6.500 6.500 0 0 1-.8 3M15.300 17.100a6.500 6.500 0 0 1-9.800-5.600M12 18v3")
            lines("M4 3.500 20 20")
        }

        "lock" -> {
            lines("M8 10.500V8a4 4 0 0 1 8 0v2.500")
            drawRoundRect(stroke, Offset(5f, 10.5f), Size(14f, 10.5f), CornerRadius(3f))
        }

        "windows" -> drawPath(path("M4 4h7.4v7.4H4ZM12.6 4H20v7.4h-7.4ZM4 12.6h7.4V20H4ZM12.6 12.6H20V20h-7.4Z"), stroke)
        "switch" -> {
            box(3f, 7.5f, 12f, 11f, 2.4f)
            lines("M8 4.500h10.600A2.400 2.400 0 0 1 21 6.900V15")
        }

        "exit" -> lines("M10 4H7a3 3 0 0 0-3 3v10a3 3 0 0 0 3 3h3M14.500 8l4 4-4 4M18 12H9.500")
        "sound", "soundoff" -> {
            drawPath(path("M4 10v4h3l4 3.500v-11L7 10Z"), stroke)
            drawPath(path("M4 10v4h3l4 3.500v-11L7 10Z"), stroke, style = pen)
            lines(if (name == "sound") "M14.500 9.200a4 4 0 0 1 0 5.600M17 6.700a7.500 7.500 0 0 1 0 10.600" else "M15 9.500l5 5M20 9.500l-5 5")
        }

        "keys" -> {
            box(2.5f, 6f, 19f, 12f, 2.8f)
            lines("M6.500 10h.01M10.200 10h.01M13.800 10h.01M17.500 10h.01M8.500 14h7")
        }

        "erase" -> lines("M8.500 6H19a2.400 2.400 0 0 1 2.400 2.400v7.200A2.400 2.400 0 0 1 19 18H8.500L2.600 12ZM12 9.800l4.400 4.400M16.400 9.800 12 14.200")
        "enter" -> lines("M19 6v5a3 3 0 0 1-3 3H5.500M9 10l-4 4 4 4")
        "left" -> lines("M19 12H5.500M11 6l-6 6 6 6")
        "right" -> lines("M5 12h13.500M13 6l6 6-6 6")
        "up" -> lines("M12 19V5.500M6 11l6-6 6 6")
        "down" -> lines("M12 5v13.500M6 13l6 6 6-6")
        "plus" -> lines("M12 5v14M5 12h14")
        "minus" -> lines("M5 12h14")
        "close" -> lines("M5 5 19 19M19 5 5 19")
        "open" -> lines("M8.500 4.500 16 12l-7.500 7.500")
        "arrow" -> lines("M7.500 16.500 16.500 7.500M9 7.500h7.500V15")
        "info" -> {
            drawCircle(stroke, 8.5f, Offset(12f, 12f), style = pen)
            lines("M12 11.500v4.500M12 8h.01")
        }

        "power" -> lines("M12 3v8M7 6a8 8 0 1 0 10 0")
        "sun" -> {
            drawCircle(stroke, 4f, Offset(12f, 12f))
            lines("M12 3v1.500M12 19.500V21M3 12h1.500M19.500 12H21M5.600 5.600l1.100 1.100M17.300 17.300l1.100 1.100M5.600 18.400l1.100-1.100M17.300 6.700l1.100-1.100")
        }
    }
}
