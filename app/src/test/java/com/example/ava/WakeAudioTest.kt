package com.example.ava

import com.example.ava.esphome.voiceassistant.BYTES_BEFORE_DETECTION
import com.example.ava.esphome.voiceassistant.MAX_BYTES_AFTER_DETECTION
import com.example.ava.esphome.voiceassistant.WakeAudio
import com.google.protobuf.ByteString
import org.junit.Test
import kotlin.test.assertEquals

private const val CHUNK = 1280

class WakeAudioTest {
    private val wakeAudio = WakeAudio()

    private fun chunk(value: Int) = ByteString.copyFrom(ByteArray(CHUNK) { value.toByte() })

    @Test
    fun should_return_audio_since_wake_word() {
        repeat(100) { wakeAudio.add(chunk(it)) }
        wakeAudio.onDetected()
        repeat(5) { wakeAudio.add(chunk(100 + it)) }

        val result = wakeAudio.take()
        assertEquals(BYTES_BEFORE_DETECTION + 6 * CHUNK, result.size())
        val expected = (0..<105).map { chunk(it) }.reduce { all, next -> all.concat(next) }
        assertEquals(expected.substring(expected.size() - result.size()), result)
    }

    @Test
    fun should_return_audio_once() {
        wakeAudio.add(chunk(1))
        wakeAudio.onDetected()
        assertEquals(chunk(1), wakeAudio.take())
        assertEquals(ByteString.EMPTY, wakeAudio.take())
        wakeAudio.add(chunk(2))
        assertEquals(ByteString.EMPTY, wakeAudio.take())
    }

    @Test
    fun should_return_nothing_without_wake_word() {
        repeat(10) { wakeAudio.add(chunk(it)) }
        assertEquals(ByteString.EMPTY, wakeAudio.take())
    }

    @Test
    fun should_forget_audio_if_streaming_does_not_start() {
        wakeAudio.add(chunk(1))
        wakeAudio.onDetected()
        repeat(MAX_BYTES_AFTER_DETECTION / CHUNK + 10) { wakeAudio.add(chunk(2)) }
        assertEquals(ByteString.EMPTY, wakeAudio.take())
    }
}
