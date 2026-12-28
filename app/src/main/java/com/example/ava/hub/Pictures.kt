package com.example.ava.hub

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import com.example.ava.hub.ui.HubApp
import com.example.ava.hub.ui.HubWallpaper
import com.example.ava.hub.ui.Pixels
import com.example.ava.hub.ui.makeLines
import kotlin.math.max
import kotlin.math.roundToInt

private const val ICON_SIZE = 192

/** Android's icons are drawn larger than what is seen of them. */
private const val ADAPTIVE_SCALE = 1.5f

/** The size of the whole screen upright, in pixels. */
@Suppress("DEPRECATION") // The new way doesn't exist before Android 11
fun Context.screenSize(): Pair<Int, Int> {
    val size = Point()
    getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size)
    return minOf(size.x, size.y) to maxOf(size.x, size.y)
}

/** Fills a whole square, the home screen cuts out its own shape. */
internal fun Drawable.toAppIcon(size: Int = ICON_SIZE): ImageBitmap {
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    if (this is AdaptiveIconDrawable) {
        val outside = ((ADAPTIVE_SCALE - 1) / 2 * size).roundToInt()
        canvas.drawColor(Color.WHITE)
        for (layer in listOf(background, foreground)) layer?.apply {
            setBounds(-outside, -outside, size + outside, size + outside)
            draw(canvas)
        }
    } else {
        val picture = createBitmap(size, size)
        setBounds(0, 0, size, size)
        draw(Canvas(picture))
        drawFlatIcon(canvas, picture)
    }
    return bitmap.asImageBitmap()
}

/** The icon in a single colour: what the app has for that, or else the lines in its icon. */
internal fun Drawable.toAppSign(icon: ImageBitmap): ImageBitmap {
    val sign = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && this is AdaptiveIconDrawable) monochrome else null
    if (sign == null) return icon.toLines()
    val size = icon.width
    val outside = ((ADAPTIVE_SCALE - 1) / 2 * size).roundToInt()
    val bitmap = createBitmap(size, size, Bitmap.Config.ALPHA_8)
    sign.setBounds(-outside, -outside, size + outside, size + outside)
    sign.draw(Canvas(bitmap))
    return bitmap.asImageBitmap()
}

internal fun HubApp.withLines() = HubApp(key, label, icon, icon.toLines())

private fun ImageBitmap.toLines(): ImageBitmap {
    val numbers = IntArray(width * height)
    asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false).getPixels(numbers, 0, width, 0, 0, width, height)
    return makeLines(Pixels(width, height, numbers)).toImage().asAndroidBitmap().extractAlpha().asImageBitmap()
}

/** An icon with a shape of its own: a tile is made to fill the square, anything else gets a white one. */
private fun drawFlatIcon(canvas: Canvas, picture: Bitmap) {
    val size = picture.width
    fun isOpaque(x: Int, y: Int) = Color.alpha(picture[x.coerceIn(0, size - 1), y.coerceIn(0, size - 1)]) > 200
    val middle = size / 2
    val left = (0 until middle).firstOrNull { isOpaque(it, middle) } ?: middle
    val top = (0 until middle).firstOrNull { isOpaque(middle, it) } ?: middle
    val right = (size - 1 downTo middle).firstOrNull { isOpaque(it, middle) } ?: middle
    val bottom = (size - 1 downTo middle).firstOrNull { isOpaque(middle, it) } ?: middle
    val width = right - left
    val height = bottom - top
    // a rounded square is still there a little inside of its corners, a circle isn't
    val inset = (minOf(width, height) * 0.11f).roundToInt()
    val isTile = width > size * 0.6f && height > size * 0.6f && minOf(width, height) > max(width, height) * 0.9f &&
            isOpaque(left + inset, top + inset) && isOpaque(right - inset, top + inset) &&
            isOpaque(left + inset, bottom - inset) && isOpaque(right - inset, bottom - inset)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val all = Rect(0, 0, size, size)
    if (isTile) {
        // the corners that are missing get the colours next to them
        paint.shader = LinearGradient(
            0f, 0f, 0f, size.toFloat(), picture[middle, top + 3] or (0xFF shl 24),
            picture[middle, bottom - 3] or (0xFF shl 24), Shader.TileMode.CLAMP
        )
        canvas.drawRect(all, paint)
        paint.shader = null
        canvas.drawBitmap(picture, Rect(left + 1, top + 1, right, bottom), all, paint)
    } else {
        canvas.drawColor(Color.WHITE)
        val edge = (size * 0.13f).roundToInt()
        canvas.drawBitmap(picture, null, Rect(edge, edge, size - edge, size - edge), paint)
    }
}

private fun Pixels.toImage() = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

/** A picture that fills a screen of this size, its middle counts. */
internal fun decodeToFill(data: ByteArray, width: Int, height: Int): Bitmap? {
    val picture = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
    if (picture.width == width && picture.height == height) return picture
    val scale = max(width / picture.width.toFloat(), height / picture.height.toFloat())
    val w = (width / scale).roundToInt().coerceAtMost(picture.width)
    val h = (height / scale).roundToInt().coerceAtMost(picture.height)
    val part = Rect((picture.width - w) / 2, (picture.height - h) / 2, (picture.width + w) / 2, (picture.height + h) / 2)
    return createBitmap(width, height).also {
        Canvas(it).drawBitmap(picture, part, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
    }
}

/** What is shown until a computer has sent its wallpaper: a calm evening sky. */
internal fun eveningSky(width: Int, height: Int): Bitmap = createBitmap(width, height).also {
    val paint = Paint(Paint.DITHER_FLAG)
    paint.shader = LinearGradient(
        0f, 0f, 0f, height.toFloat(),
        intArrayOf(0xFF6F7F9C.toInt(), 0xFFB7A9BE.toInt(), 0xFF5A6A8C.toInt(), 0xFF232C44.toInt(), 0xFF141926.toInt()),
        floatArrayOf(0f, 0.34f, 0.5f, 0.78f, 1f), Shader.TileMode.CLAMP
    )
    Canvas(it).drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
}

/** Half as many numbers are enough for the glass, and make it as soft as on the computer. */
internal fun Bitmap.toWallpaper(): HubWallpaper {
    val half = scale(width / 2, height / 2)
    val numbers = IntArray(half.width * half.height)
    half.getPixels(numbers, 0, half.width, 0, 0, half.width, half.height)
    return HubWallpaper(asImageBitmap(), Pixels(half.width, half.height, numbers), Pixels::toImage)
}
