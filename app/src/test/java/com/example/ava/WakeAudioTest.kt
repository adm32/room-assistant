package com.example.ava

import com.example.ava.esphome.voiceassistant.BYTES_BEFORE_DETECTION
import com.example.ava.esphome.voiceassistant.BYTES_BEFORE_DETECTION_IF_PAUSED
import com.example.ava.esphome.voiceassistant.MAX_BYTES_AFTER_DETECTION
import com.example.ava.esphome.voiceassistant.WakeAudio
import com.google.protobuf.ByteString
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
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

    /** 40 ms that are as loud as [level]. */
    private fun sound(level: Int): ByteString {
        val audio = ByteBuffer.allocate(CHUNK).order(ByteOrder.LITTLE_ENDIAN)
        repeat(CHUNK / 2) { audio.putShort((if (it % 2 == 0) level else -level).toShort()) }
        return ByteString.copyFrom(audio.apply { flip() })
    }

    /** What is streamed for a wake word of 0.56 s that is detected 0.12 s later, and what follows. */
    private fun sizeFor(vararg after: Int): Int {
        repeat(50) { wakeAudio.add(sound(20)) }
        repeat(14) { wakeAudio.add(sound(3000)) }
        after.forEachIndexed { index, level ->
            wakeAudio.add(sound(level))
            if (index == 2) wakeAudio.onDetected()
        }
        return wakeAudio.take().size() - (after.size - 3) * CHUNK
    }

    @Test
    fun should_leave_out_the_wake_word_after_a_pause() {
        assertEquals(BYTES_BEFORE_DETECTION_IF_PAUSED, sizeFor(20, 20, 20, 20))
        assertEquals(BYTES_BEFORE_DETECTION_IF_PAUSED, sizeFor(3000, 20, 20, 20, 20, 2000, 2000))
    }

    @Test
    fun should_keep_the_wake_word_of_a_sentence() {
        val all = BYTES_BEFORE_DETECTION + CHUNK
        assertEquals(all, sizeFor(2000, 2000, 2000, 2000, 2000))
        // The silence before a K or P is no pause
        assertEquals(all, sizeFor(20, 20, 20, 2000, 2000, 2000, 20, 20, 2000))
        // In a loud room, a pause can't be told apart
        assertEquals(all, sizeFor(1000, 1000, 1000, 1000, 1000))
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
