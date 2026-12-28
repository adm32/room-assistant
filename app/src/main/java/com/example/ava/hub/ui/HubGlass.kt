package com.example.ava.hub.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

// The corner of a widget starts to curve a little earlier than a circle: |x|^2.4 + |y|^2.4 = 1
private const val CORNER_REACH = 1.16f
private const val CORNER_POWER = 2.4f

/** The radius of an app icon, as a part of its size. */
const val ICON_RADIUS = 0.262f

private fun reachOf(width: Float, height: Float, radius: Float): Pair<Float, Float> {
    val half = min(width, height) / 2
    return if (radius >= half - 0.75f) half to 2f
    else min(half, radius * CORNER_REACH) to CORNER_POWER
}

fun smoothCorners(size: Size, radius: Float): Path {
    val (reach, power) = reachOf(size.width, size.height, radius)
    val path = Path()
    val steps = 24
    for (quarter in 0 until 4) {
        val cx = if (quarter < 2) size.width - reach else reach
        val cy = if (quarter == 0 || quarter == 3) reach else size.height - reach
        for (i in 0..steps) {
            val angle = (quarter - 1 + i.toFloat() / steps) * PI.toFloat() / 2
            val c = cos(angle)
            val s = sin(angle)
            val x = cx + reach * sign(c) * abs(c).pow(2 / power)
            val y = cy + reach * sign(s) * abs(s).pow(2 / power)
            if (quarter == 0 && i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
    }
    path.close()
    return path
}

/** Smooth corners. The radius is in pixels, or a part of the size if it is less than 1. */
class SmoothShape(private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Generic(
            smoothCorners(size, if (radius < 1) radius * min(size.width, size.height) else radius)
        )
}

/** A picture as numbers, 0xAARRGGBB. */
class Pixels(val width: Int, val height: Int, val argb: IntArray)

/**
 * Liquid glass over the wallpaper: the outer 21 points bend what is behind, the colours are mixed
 * and the top and bottom edges catch the light. It is made once and then only drawn, because
 * neither the wallpaper nor the glass moves.
 *
 * @param area where the glass is on the screen, in pixels
 * @param wallScale how many pixels of [wall] there are for one of the screen
 * @param point how many pixels one point of the design has
 */
fun makeGlass(wall: Pixels, wallScale: Float, area: Rect, radius: Float, point: Float): Pixels {
    val width = area.width.toInt()
    val height = area.height.toInt()
    val out = IntArray(width * height)
    val halfW = width / 2f
    val halfH = height / 2f
    val half = min(halfW, halfH)
    val (reach, power) = reachOf(area.width, area.height, radius)
    fun distance(x: Float, y: Float): Float {
        val qx = abs(x) - halfW + reach
        val qy = abs(y) - halfH + reach
        val mx = max(qx, 0f)
        val my = max(qy, 0f)
        val far = if (mx == 0f) my else if (my == 0f) mx
        else (mx.pow(power) + my.pow(power)).pow(1 / power)
        return min(max(qx, qy), 0f) + far - reach
    }

    val bevel = min(21f * point, half)
    val bend = bevel * min(62f / 21f, half * 1.5f / bevel)
    val color = FloatArray(3)
    for (y in 0 until height) for (x in 0 until width) {
        val px = x + 0.5f - halfW
        val py = y + 0.5f - halfH
        val d = distance(px, py)
        val cover = (0.5f - d).coerceIn(0f, 1f)
        if (cover == 0f) continue
        var dx = 0f
        var dy = 0f
        var light = 0f
        if (d > -bevel - 1) {
            var nx = distance(px + 0.5f, py) - distance(px - 0.5f, py)
            var ny = distance(px, py + 0.5f) - distance(px, py - 0.5f)
            val length = sqrt(nx * nx + ny * ny)
            if (length > 0.0001f) {
                nx /= length
                ny /= length
            }
            val t = (1 + d / bevel).coerceIn(0f, 1f)
            val by = (1 - sqrt(1 - t * t)) * bend
            dx = -nx * by
            dy = -ny * by
            val depth = max(-d, 0f) / point
            light = ny * ny * (0.19f * (1 - smooth(0.2f, 1.1f, depth)) + 0.04f * exp(-depth / 2.4f)) -
                    nx * nx * nx * nx * 0.085f * (1 - smooth(0.5f, 1.3f, depth))
        }
        wall.sample(
            (area.left + x + 0.5f + dx) * wallScale, (area.top + y + 0.5f + dy) * wallScale, color
        )
        val (r, g, b) = color
        out[y * width + x] = ((cover * 255 + 0.5f).toInt() shl 24) or
                (part(0.767f * r + 0.043f * g - 0.127f * b + 0.0976f, light * 0.92f) shl 16) or
                (part(-0.044f * r + 0.665f * g + 0.047f * b + 0.1043f, light) shl 8) or
                part(-0.401f * r + 0.025f * g + 1.049f * b + 0.1047f, light * 1.14f)
    }
    return Pixels(width, height, out)
}

private fun part(value: Float, light: Float) =
    ((value.coerceIn(0f, 1f) + light).coerceIn(0f, 1f) * 255 + 0.5f).toInt()

/** The colour between four pixels. */
private fun Pixels.sample(x: Float, y: Float, into: FloatArray) {
    val fx = (x - 0.5f).coerceIn(0f, width - 1.001f)
    val fy = (y - 0.5f).coerceIn(0f, height - 1.001f)
    val x0 = fx.toInt()
    val y0 = fy.toInt()
    val wx = fx - x0
    val wy = fy - y0
    val at = y0 * width + x0
    val a = argb[at]
    val b = argb[at + 1]
    val c = argb[at + width]
    val d = argb[at + width + 1]
    for (i in 0 until 3) {
        val shift = 16 - 8 * i
        val top = (a shr shift and 255) * (1 - wx) + (b shr shift and 255) * wx
        val bottom = (c shr shift and 255) * (1 - wx) + (d shr shift and 255) * wx
        into[i] = (top * (1 - wy) + bottom * wy) / 255f
    }
}

/** Only the lines of a picture, white and see-through: where one colour ends and another begins. */
fun makeLines(picture: Pixels): Pixels = with(picture) {
    val step = (width / 96).coerceAtLeast(1)
    fun at(x: Int, y: Int) = argb[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]
    fun apart(a: Int, b: Int) = (0..16 step 8).maxOf { abs((a shr it and 255) - (b shr it and 255)) }
    Pixels(width, height, IntArray(argb.size) { i ->
        val x = i % width
        val y = i / width
        val change = hypot(
            apart(at(x - step, y), at(x + step, y)).toFloat(), apart(at(x, y - step), at(x, y + step)).toFloat()
        )
        ((smooth(24f, 88f, change) * 255).toInt() shl 24) or 0xFFFFFF
    })
}

/** The picture, much smaller and so soft that only its colours are left, for behind the apps. */
fun makeSoft(picture: Pixels): Pixels {
    val step = (picture.width / 90).coerceAtLeast(1)
    val width = picture.width / step
    val height = picture.height / step
    var now = Array(3) { FloatArray(width * height) }
    for (y in 0 until height) for (x in 0 until width) {
        val sums = IntArray(3)
        for (dy in 0 until step) for (dx in 0 until step) {
            val color = picture.argb[(y * step + dy) * picture.width + x * step + dx]
            for (i in 0 until 3) sums[i] += color shr (16 - 8 * i) and 255
        }
        for (i in 0 until 3) now[i][y * width + x] = sums[i] / (step * step).toFloat()
    }
    // three times an average along both sides looks like a real blur
    val reach = width / 14
    repeat(3) { now = Array(3) { now[it].average(width, height, reach, 1, width).average(height, width, reach, width, 1) } }
    return Pixels(width, height, IntArray(width * height) { at ->
        (0 until 3).fold(0xFF) { all, i -> (all shl 8) or now[i][at].roundToInt().coerceIn(0, 255) }
    })
}

/** Every number becomes the average of its neighbours. [step] leads to the next one, [line] to the next line. */
private fun FloatArray.average(length: Int, lines: Int, reach: Int, step: Int, line: Int): FloatArray {
    val out = FloatArray(size)
    for (l in 0 until lines) {
        fun at(i: Int) = this[l * line + i.coerceIn(0, length - 1) * step]
        var sum = 0f
        for (i in -reach..reach) sum += at(i)
        for (i in 0 until length) {
            out[l * line + i * step] = sum / (2 * reach + 1)
            sum += at(i + reach + 1) - at(i - reach)
        }
    }
    return out
}
