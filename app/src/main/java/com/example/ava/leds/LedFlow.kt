package com.example.ava.leds

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.time.Duration
import kotlin.time.DurationUnit

/**
 * Colours that an LED strip goes through again and again, as 0xRRGGBB. It takes [seconds] from each
 * one to the next.
 */
@Serializable
data class LedFlow(val colors: List<Int>, val seconds: Float) {
    /** The colour this long after the start. It changes slowest near the chosen ones. */
    fun at(elapsed: Duration): Int {
        val position = elapsed.toDouble(DurationUnit.SECONDS) / seconds
        val index = floor(position)
        val from = colors[(index % colors.size).toInt()]
        val to = colors[((index + 1) % colors.size).toInt()]
        val way = (1 - cos(PI * (position - index))) / 2
        return CHANNELS.fold(0) { color, shift ->
            val start = from shr shift and 0xff
            val end = to shr shift and 0xff
            color or (Math.round(start + (end - start) * way).toInt() shl shift)
        }
    }

    /** The colours in hex and the time, like "7A00FF 0050FF 8s". */
    override fun toString(): String {
        val time = if (seconds % 1 == 0f) seconds.toInt().toString() else seconds.toString()
        return colors.joinToString("") { "%06X ".format(it) } + time + "s"
    }

    companion object {
        private val CHANNELS = listOf(16, 8, 0)
        private val SECONDS = 0.5f..600f

        /** Matches what [parse] understands, and nothing at all. */
        const val PATTERN = """^(([0-9A-Fa-f]{6} ){2,12}[0-9]{1,3}(\.[0-9]{1,2})?s)?$"""

        /** Reads the form that [toString] writes, null if it is something else. */
        fun parse(text: String): LedFlow? {
            if (text.isEmpty() || !Regex(PATTERN).matches(text)) return null
            val parts = text.split(' ')
            return LedFlow(
                colors = parts.dropLast(1).map { it.toInt(16) },
                seconds = parts.last().dropLast(1).toFloat().coerceIn(SECONDS)
            )
        }
    }
}
