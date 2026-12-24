package com.example.ava

import com.example.ava.esphome.voiceassistant.SpeechAfterWakeWord
import com.google.protobuf.ByteString
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import kotlin.test.assertEquals

class SpeechAfterWakeWordTest {
    /** 40 ms of noise, like the microphone sends it. */
    private fun chunk(level: Int): ByteString {
        val random = Random(level)
        val audio = ByteBuffer.allocate(1280).order(ByteOrder.LITTLE_ENDIAN)
        repeat(640) { audio.putShort((random.nextInt(-level, level + 1)).toShort()) }
        return ByteString.copyFrom(audio.apply { flip() })
    }

    /** The answers for a room, a wake word of 0.6 s and what follows, each with a level. */
    private fun answers(room: Int, wakeWord: Int, vararg after: Int): List<Boolean> {
        val speech = SpeechAfterWakeWord()
        repeat(50) { speech.add(chunk(room)) }
        repeat(15) { speech.add(chunk(wakeWord)) }
        speech.onDetected()
        return after.toList().mapNotNull { speech.add(chunk(it)) }
    }

    private fun times(count: Int, level: Int) = IntArray(count) { level }

    @Test
    fun should_notice_a_pause() {
        assertEquals(listOf(false), answers(10, 1000, *times(30, 10)))
        assertEquals(listOf(false), answers(100, 1000, *times(30, 100)))
        // The end of the wake word itself
        assertEquals(listOf(false), answers(10, 1000, 1000, *times(30, 10)))
    }

    @Test
    fun should_notice_a_command() {
        assertEquals(listOf(true), answers(10, 1000, *times(30, 800)))
        // After a short gap between the words
        assertEquals(listOf(true), answers(10, 1000, *times(4, 10), *times(26, 800)))
        assertEquals(listOf(true), answers(10, 60, *times(30, 50)))
    }

    @Test
    fun should_only_answer_after_a_wake_word() {
        val speech = SpeechAfterWakeWord()
        assertEquals(emptyList(), List(100) { speech.add(chunk(500)) }.filterNotNull())
    }
}
