package com.example.ava

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ava.esphome.android.wakeword.MicroWakeWord
import com.example.ava.esphome.microphone.Microphone
import com.example.ava.esphome.voiceassistant.AudioResult
import com.example.ava.esphome.voiceassistant.VoiceInputImpl
import com.example.ava.settings.SettingState
import com.example.ava.settings.builtInWakeWords
import com.example.ava.wakewords.models.Sensitivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

private const val CHUNK_SIZE = 1280 // 40 ms
private const val WAV_HEADER_SIZE = 44

/**
 * Plays recordings of someone who faces away from the phone to everything that listens for "Gemini".
 * The voices are made by a computer.
 */
@RunWith(AndroidJUnit4::class)
class GeminiTest {
    private class Recording(name: String) : Microphone {
        private val audio = InstrumentationRegistry.getInstrumentation().context.assets
            .open("speech/$name.wav").use { it.readBytes() }.drop(WAV_HEADER_SIZE).toByteArray()
        private var position = 0
        override fun start() {}
        override fun read(): ByteBuffer {
            if (position + CHUNK_SIZE > audio.size) throw EndOfRecording()
            // The models read it directly from the memory, like from the real microphone
            return ByteBuffer.allocateDirect(CHUNK_SIZE).apply {
                put(audio, position, CHUNK_SIZE)
                flip()
                position += CHUNK_SIZE
            }
        }

        override fun stop() {}
        override fun close() {}
    }

    private class EndOfRecording : Error()

    private fun <T> state(value: T) = MutableStateFlow(value).let { SettingState(it) { new -> it.value = new } }

    /** Whether someone kept talking after each "Gemini" in a recording, and how much audio followed. */
    private fun listenTo(name: String): List<Pair<Boolean, Int>> = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = VoiceInputImpl(
            microphone = flowOf(Recording(name)),
            wakeWord = MicroWakeWord(),
            availableWakeWords = { builtInWakeWords(context) },
            availableStopWords = { emptyList() },
            activeWakeWords = state(listOf("gemini")),
            activeStopWords = state(emptyList()),
            muted = state(false),
            sensitivity = flowOf(Sensitivity.HIGH),
            playsWakeSound = { true }
        )
        val detections = mutableListOf<AudioResult.WakeDetected>()
        var streamed = 0
        withTimeout(30_000) {
            input.start().catch { if (it !is EndOfRecording) throw it }.collect {
                when (it) {
                    is AudioResult.WakeDetected -> {
                        detections += it
                        if (it.keepsTalking.await()) input.isStreaming = true
                    }

                    is AudioResult.Audio -> streamed += it.audio.size()
                    is AudioResult.StopDetected -> {}
                }
            }
        }
        detections.map { it.keepsTalking.await() to streamed }
    }

    @Test
    fun should_hear_a_command_without_a_pause() {
        val (keepsTalking, streamed) = listenTo("gemini_command").single()
        assertTrue(keepsTalking)
        // The recording goes on for 2.4 s after the name, none of it may be missing
        assertTrue("Only $streamed bytes were streamed", streamed >= 2.3 * 32_000)
    }

    @Test
    fun should_notice_a_pause() = assertEquals(listOf(false to 0), listenTo("gemini_pause"))

    @Test
    fun should_ignore_other_words() = assertEquals(emptyList<Pair<Boolean, Int>>(), listenTo("other_words"))
}
