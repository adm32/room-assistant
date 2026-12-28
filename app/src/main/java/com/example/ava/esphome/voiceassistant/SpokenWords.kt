package com.example.ava.esphome.voiceassistant

import com.google.protobuf.ByteString
import kotlin.math.log10
import kotlin.math.sqrt

/** What was understood and what the answer is, for showing it. */
data class SpokenWords(val request: String = "", val reply: String = "")

private const val QUIET = -52f
private const val LOUD = -16f

/** How loud 16-bit sound is, from 0 (a quiet room) to 1 (somebody speaks close to the phone). */
internal fun loudness(audio: ByteString): Float {
    var sum = 0.0
    var count = 0
    // every fourth sample is enough to move a wave
    for (i in 0 until audio.size() - 1 step 8) {
        val sample = (audio.byteAt(i).toInt() and 0xFF) or (audio.byteAt(i + 1).toInt() shl 8)
        sum += sample.toDouble() * sample
        count++
    }
    if (count == 0 || sum == 0.0) return 0f
    val decibels = 20 * log10(sqrt(sum / count) / Short.MAX_VALUE)
    return ((decibels.toFloat() - QUIET) / (LOUD - QUIET)).coerceIn(0f, 1f)
}
