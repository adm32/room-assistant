package com.example.ava.hub

import com.example.ava.leds.LedState
import com.example.ava.leds.LedStrip
import kotlin.math.pow
import kotlin.math.roundToInt

/** White on an LED strip needs less green and blue than on a screen, because these shine stronger than red. */
private const val USUAL_WHITE = 0xFFB380

/** Below this it is too dark to have a colour. */
private const val DARK = 0.02f

/**
 * The colour that an eye sees on a strip in this state, as a screen shows it, as bright as it can
 * be. Null while it is dark. A strip shines twice as bright with twice the value, a screen doesn't.
 * [white] are the values that make this strip white.
 */
internal fun LedState.asSeen(white: Int = USUAL_WHITE): Int? {
    val light = listOf(red to 16, green to 8, blue to 0)
        .map { (value, shift) -> value * 255 / (white shr shift and 0xff).coerceAtLeast(20) }
    val most = light.max()
    if (most < DARK) return null
    return light.fold(0) { color, value -> color shl 8 or ((value / most).pow(1 / 2.2f) * 255).roundToInt() }
}

/** The colours of the strips at this moment, from left to right. The dark ones are left out. */
internal fun List<LedStrip>.glow(whites: List<Int>) =
    mapIndexedNotNull { index, strip -> strip.shownState.asSeen(whites.getOrNull(index) ?: USUAL_WHITE) }
