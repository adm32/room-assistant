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
import com.google.protobuf.ByteString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.util.Collections
import kotlin.time.Duration.Companion.seconds

private const val CHUNK_SIZE = 1280
private const val CHUNK_MILLIS = 40L
private const val BYTES_PER_SECOND = 32_000.0
private const val WAV_HEADER_SIZE = 44

/**
 * Plays recordings of someone who faces away from the phone to everything that listens for "Gemini".
 * The voices are made by a computer.
 */
@RunWith(AndroidJUnit4::class)
class GeminiTest {
    private class Recording(name: String) : Microphone {
        val audio = InstrumentationRegistry.getInstrumentation().context.assets
            .open("speech/$name.wav").use { it.readBytes() }.drop(WAV_HEADER_SIZE).toByteArray()
        private var position = 0
        val ended = CompletableDeferred<Unit>()
        override fun start() {}
        override fun read(): ByteBuffer {
            Thread.sleep(CHUNK_MILLIS) // As fast as someone speaks
            // The models read it directly from the memory, like from the real microphone
            val chunk = ByteBuffer.allocateDirect(CHUNK_SIZE)
            if (position + CHUNK_SIZE > audio.size) {
                ended.complete(Unit)
                return chunk
            }
            chunk.put(audio, position, CHUNK_SIZE).flip()
            position += CHUNK_SIZE
            return chunk
        }

        override fun stop() {}
        override fun close() {}
    }

    private fun <T> state(value: T) = MutableStateFlow(value).let { SettingState(it) { new -> it.value = new } }

    /**
     * Whether someone kept talking after each "Gemini" in a recording, and the second of the
     * recording from which Home Assistant hears it, or null if it doesn't.
     */
    private fun listenTo(name: String): List<Pair<Boolean, Double?>> = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val recording = Recording(name)
        val input = VoiceInputImpl(
            microphone = flowOf(recording),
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
        var streamed = ByteString.EMPTY
        val listening = launch(Dispatchers.Default) {
            input.start().collect {
                when (it) {
                    is AudioResult.WakeDetected -> {
                        detections += it
                        if (it.keepsTalking.await()) input.isStreaming = true
                    }

                    is AudioResult.Audio -> streamed = streamed.concat(it.audio)
                    is AudioResult.StopDetected -> {}
                }
            }
        }
        withTimeout(30.seconds) { recording.ended.await() }
        delay(1.seconds)
        listening.cancelAndJoin()
        val start = if (streamed.isEmpty) null else {
            val beginning = streamed.substring(0, CHUNK_SIZE).toByteArray().asList()
            Collections.indexOfSubList(recording.audio.asList(), beginning) / BYTES_PER_SECOND
        }
        detections.map { it.keepsTalking.await() to start }
    }

    @Test
    fun should_hear_a_command_without_a_pause() {
        val (keepsTalking, start) = listenTo("gemini_command").single()
        assertTrue(keepsTalking)
        // The name ends after 2.43 s and the command begins 0.1 s later
        assertTrue("Home Assistant hears it from $start s", start!! in 2.2..2.53)
    }

    @Test
    fun should_notice_a_pause() = assertEquals(listOf(false to null), listenTo("gemini_pause"))

    @Test
    fun should_ignore_other_words() = assertEquals(emptyList<Pair<Boolean, Double?>>(), listenTo("other_words"))
}
