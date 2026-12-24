package com.example.ava.esphome.voiceassistant

import com.google.protobuf.ByteString
import java.nio.ByteOrder
import kotlin.math.sqrt

private const val SAMPLES_PER_FRAME = 320 // 20 ms at 16 kHz
private const val FRAMES_BEFORE = 90
private const val WAKE_WORD_FRAMES = 40
private const val SKIPPED_FRAMES = 3 // The end of the wake word
internal const val FRAMES_AFTER = 22
private const val MIN_LOUD_FRAMES = 5

/**
 * Finds out whether someone says a command right after the wake word, or waits for the wake sound.
 * Compares how loud it is after the wake word with the wake word itself and with the room before it.
 */
internal class SpeechAfterWakeWord {
    private val levels = ArrayDeque<Float>()
    private var sum = 0f
    private var samples = 0
    private var threshold: Float? = null
    private var framesAfter = 0
    private var loudFrames = 0

    /** Whether the answer for the last wake word is still missing. */
    val isWaiting get() = threshold != null

    /** Call after adding the chunk in which the wake word was detected. */
    fun onDetected() {
        val wakeWord = levels.takeLast(WAKE_WORD_FRAMES).percentile(80)
        val room = levels.dropLast(WAKE_WORD_FRAMES).percentile(30)
        threshold = maxOf(wakeWord / 4, sqrt(wakeWord * room))
        framesAfter = 0
        loudFrames = 0
    }

    /** Adds audio. Returns the answer once, a moment after the wake word, otherwise null. */
    fun add(chunk: ByteString): Boolean? {
        var result: Boolean? = null
        val audio = chunk.asReadOnlyByteBuffer().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        while (audio.hasRemaining()) {
            val sample = audio.get().toFloat()
            sum += sample * sample
            if (++samples < SAMPLES_PER_FRAME) continue
            result = addFrame(sqrt(sum / samples) + 1) ?: result
            sum = 0f
            samples = 0
        }
        return result
    }

    private fun addFrame(level: Float): Boolean? {
        if (levels.size == FRAMES_BEFORE) levels.removeFirst()
        levels.add(level)
        val threshold = threshold ?: return null
        if (++framesAfter > SKIPPED_FRAMES && level > threshold) loudFrames++
        if (framesAfter < FRAMES_AFTER) return null
        this.threshold = null
        return loudFrames >= MIN_LOUD_FRAMES
    }

    private fun List<Float>.percentile(percent: Int) =
        if (isEmpty()) 0f else sorted()[(size - 1) * percent / 100]
}
