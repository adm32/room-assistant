package com.example.ava.esphome.voiceassistant

import com.google.protobuf.ByteString

private const val BYTES_PER_MILLISECOND = 32 // 16 kHz, 16-bit, mono

// Wake words are detected after they end, when the command may have started already: about 70 ms
// later if someone speaks slowly, but 160 ms and more if they rush
internal const val BYTES_BEFORE_DETECTION = 250 * BYTES_PER_MILLISECOND

// Streaming normally starts a moment after the detection. If it doesn't, nobody needs the audio.
internal const val MAX_BYTES_AFTER_DETECTION = 3000 * BYTES_PER_MILLISECOND

/**
 * Keeps the audio from shortly before a wake word was detected until streaming starts, so that the
 * first words of a command aren't lost when someone speaks without a pause.
 */
internal class WakeAudio {
    private var audio = ByteString.EMPTY
    private var isDetected = false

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
    }

    /** Call if the audio since the wake word isn't needed. */
    fun forget() {
        isDetected = false
    }

    /** Returns the audio to stream first, empty if no wake word started the streaming. */
    fun take(): ByteString {
        val result = if (isDetected) audio else ByteString.EMPTY
        audio = ByteString.EMPTY
        isDetected = false
        return result
    }

    private fun keepLast(size: Int) {
        if (audio.size() > size) audio = audio.substring(audio.size() - size)
    }
}
