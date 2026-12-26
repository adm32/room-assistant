package com.example.ava.esphome.voiceassistant

import com.google.protobuf.ByteString
import java.nio.ByteOrder

private const val BYTES_PER_MILLISECOND = 32 // 16 kHz, 16-bit, mono

// The whole wake word. Speech recognition understands a command that follows without a pause far
// better together with it than from somewhere in the middle of the sentence.
internal const val BYTES_BEFORE_DETECTION = 800 * BYTES_PER_MILLISECOND

// After a pause, the wake word must not be sent: Home Assistant would think that it was the whole
// command. Wake words are detected 70 to 250 ms after they end, so little of it is left.
internal const val BYTES_BEFORE_DETECTION_IF_PAUSED = 250 * BYTES_PER_MILLISECOND

// A pause is this much quieter than the wake word (15 dB, as power) and longer than a consonant
private const val PAUSE_LEVEL = 0.0316
private const val PAUSE_FRAMES = 15
private const val FRAME = 10 * BYTES_PER_MILLISECOND

// Streaming normally starts a moment after the detection. If it doesn't, nobody needs the audio.
internal const val MAX_BYTES_AFTER_DETECTION = 3000 * BYTES_PER_MILLISECOND

/**
 * Keeps the audio from a wake word until streaming starts, so that the first words of a command
 * aren't lost when someone speaks without a pause.
 */
internal class WakeAudio {
    private var audio = ByteString.EMPTY
    private var isDetected = false
    private var sizeWhenDetected = 0

    /** Adds audio that isn't streamed. */
    fun add(chunk: ByteString) {
        audio = audio.concat(chunk)
        if (isDetected && audio.size() > BYTES_BEFORE_DETECTION + MAX_BYTES_AFTER_DETECTION)
            isDetected = false
        if (!isDetected) keepLast(BYTES_BEFORE_DETECTION + chunk.size())
    }

    /** Call after adding the chunk in which the wake word was detected. */
    fun onDetected() {
        isDetected = true
        sizeWhenDetected = audio.size()
    }

    /** Call if the audio since the wake word isn't needed. */
    fun forget() {
        isDetected = false
    }

    /** Returns the audio to stream first, empty if no wake word started the streaming. */
    fun take(): ByteString {
        val result = when {
            !isDetected -> ByteString.EMPTY
            hasPause() -> audio.substring(maxOf(0, sizeWhenDetected - BYTES_BEFORE_DETECTION_IF_PAUSED))
            else -> audio
        }
        audio = ByteString.EMPTY
        isDetected = false
        return result
    }

    /** Whether it was quiet for a moment since the wake word. */
    private fun hasPause(): Boolean {
        val start = maxOf(0, sizeWhenDetected - BYTES_BEFORE_DETECTION)
        val samples = audio.substring(start).asReadOnlyByteBuffer().order(ByteOrder.LITTLE_ENDIAN)
            .asShortBuffer()
        val levels = List(samples.remaining() * 2 / FRAME) { frame ->
            (0 until FRAME / 2).sumOf { samples[frame * FRAME / 2 + it].toDouble().let { x -> x * x } }
        }
        val wakeWord = levels.take(BYTES_BEFORE_DETECTION / FRAME).sorted()
        if (wakeWord.isEmpty()) return false
        val quiet = wakeWord[wakeWord.size * 9 / 10] * PAUSE_LEVEL
        var frames = 0
        // The first half is the wake word itself, or the time before it
        return levels.drop(BYTES_BEFORE_DETECTION / FRAME / 2).any {
            frames = if (it < quiet) frames + 1 else 0
            frames >= PAUSE_FRAMES
        }
    }

    private fun keepLast(size: Int) {
        if (audio.size() > size) audio = audio.substring(audio.size() - size)
    }
}
