package com.example.ava

import com.example.ava.esphome.microphone.Microphone
import com.example.ava.esphome.voiceassistant.AudioResult
import com.example.ava.esphome.voiceassistant.VoiceInputImpl
import com.example.ava.esphome.wakeword.WakeWord
import com.example.ava.settings.SettingState
import com.example.ava.stubs.StubMicrophone
import com.example.ava.stubs.StubWakeWord
import com.example.ava.stubs.stubSettingState
import com.example.ava.stubs.stubWakeWordWithId
import com.example.ava.wakewords.models.WakeWordWithId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceInputTest {
    fun createVoiceInput(
        microphone: Microphone = StubMicrophone(),
        wakeWord: WakeWord = StubWakeWord(),
        availableWakeWords: List<WakeWordWithId> = emptyList(),
        availableStopWords: List<WakeWordWithId> = emptyList(),
        activeWakeWords: List<String> = availableWakeWords.map { it.id },
        activeStopWords: List<String> = availableStopWords.map { it.id },
        muted: SettingState<Boolean> = stubSettingState(false),
        playsWakeSound: Boolean = false,
        dispatcher: CoroutineDispatcher = Dispatchers.IO
    ) = VoiceInputImpl(
        microphone = flowOf(microphone),
        wakeWord = wakeWord,
        availableWakeWords = { availableWakeWords },
        availableStopWords = { availableStopWords },
        activeWakeWords = stubSettingState(activeWakeWords),
        activeStopWords = stubSettingState(activeStopWords),
        muted = muted,
        playsWakeSound = { playsWakeSound },
        dispatcher = dispatcher
    )

    @Test
    fun should_close_microphone_when_flow_cancelled() = runTest {
        val started = CompletableDeferred<Unit>()
        var microphoneStopped = false
        val microphone = object : StubMicrophone() {
            override fun start() {
                started.complete(Unit)
            }

            override fun stop() {
                microphoneStopped = true
            }
        }
        val voiceInput = createVoiceInput(
            microphone = microphone
        )

        val job = voiceInput.start().launchIn(this)
        started.await()
        job.cancelAndJoin()

        assertTrue(microphoneStopped)
    }

    @Test
    fun should_start_the_microphone_again_after_an_error() = runTest {
        var starts = 0
        val voiceInput = createVoiceInput(
            microphone = object : StubMicrophone() {
                override fun start() {
                    starts++
                }

                override fun read(): ByteBuffer {
                    check(starts > 1) { "The microphone is gone" }
                    return super.read()
                }
            },
            availableWakeWords = listOf(stubWakeWordWithId(id = "wake", wakeWord = "wake")),
            dispatcher = StandardTestDispatcher(testScheduler)
        )

        assertTrue(voiceInput.start().first() is AudioResult.WakeDetected)
        assertEquals(2, starts)
    }

    @Test
    fun should_clear_wake_words_when_flow_cancelled() = runTest {
        val started = CompletableDeferred<Unit>()
        var wakeWordsCleared = false
        val voiceInput = createVoiceInput(
            wakeWord = object : StubWakeWord() {
                override suspend fun setWakeWords(wakeWords: List<WakeWordWithId>) {
                    started.complete(Unit)
                    super.setWakeWords(wakeWords)
                }

                override fun clearWakeWords() {
                    wakeWordsCleared = true
                }
            }
        )

        val job = voiceInput.start().launchIn(this)
        started.await()
        job.cancelAndJoin()

        assertTrue(wakeWordsCleared)
    }

    @Test
    fun should_stop_microphone_and_clear_wake_words_when_muted() = runTest {
        val started = CompletableDeferred<Unit>()
        val microphoneStopped = CompletableDeferred<Unit>()
        val wakeWordsCleared = CompletableDeferred<Unit>()
        val voiceInput = createVoiceInput(
            microphone = object : StubMicrophone() {
                override fun start() {
                    started.complete(Unit)
                }

                override fun stop() {
                    microphoneStopped.complete(Unit)
                }
            },
            wakeWord = object : StubWakeWord() {
                override fun clearWakeWords() {
                    wakeWordsCleared.complete(Unit)
                }
            }
        )

        voiceInput.start().launchIn(backgroundScope)
        started.await()
        voiceInput.muted.set(true)

        microphoneStopped.await()
        wakeWordsCleared.await()
    }

    @Test
    fun should_emit_wake_detected_for_wake_word() = runTest {
        val wakeWords = listOf(
            stubWakeWordWithId(id = "wake1", wakeWord = "wake1"),
            stubWakeWordWithId(id = "wake2", wakeWord = "wake2")
        )
        val stopWords = listOf(stubWakeWordWithId(id = "stop", wakeWord = "stop"))
        val voiceInput = createVoiceInput(
            wakeWord = object : StubWakeWord() {
                override fun detect(audio: ByteBuffer): List<String> =
                    listOf(wakeWords[0]).map { it.id }
            },
            availableWakeWords = wakeWords,
            availableStopWords = stopWords
        )

        val result = voiceInput.start().first()
        assertEquals(
            (result as AudioResult.WakeDetected).wakeWord,
            wakeWords[0].wakeWord.wake_word
        )
    }

    /**
     * Detects a wake word in the 50th chunk and starts streaming once it is known whether someone
     * [talks] on. Returns the numbers of the first chunks that were streamed. The wake word is included if
     * someone talks on, otherwise 250 ms before the detection.
     */
    private suspend fun streamedChunks(playsWakeSound: Boolean, talks: Boolean): List<Int> {
        val wakeWord = stubWakeWordWithId(id = "wake", wakeWord = "wake")
        var count = 0
        lateinit var voiceInput: VoiceInputImpl
        voiceInput = createVoiceInput(
            microphone = object : StubMicrophone() {
                override fun read(): ByteBuffer {
                    count++
                    if (count == 70) voiceInput.isStreaming = true
                    // The level is high for the wake word and the command, the number is the last sample
                    val level = if (count in 35..50 || (talks && count > 50)) 1000 else 1
                    return ByteBuffer.allocate(1280).order(ByteOrder.LITTLE_ENDIAN).apply {
                        repeat(639) { putShort(level.toShort()) }
                        putShort(count.toShort())
                        flip()
                    }
                }
            },
            wakeWord = object : StubWakeWord() {
                override fun detect(audio: ByteBuffer) = if (count == 50) listOf("wake") else emptyList()
            },
            availableWakeWords = listOf(wakeWord),
            playsWakeSound = playsWakeSound
        )
        val results = voiceInput.start().take(5).toList()
        val detected = results.first() as AudioResult.WakeDetected
        assertEquals(talks || !playsWakeSound, detected.keepsTalking.await())
        return results.filterIsInstance<AudioResult.Audio>().flatMap { result ->
            val samples = result.audio.asReadOnlyByteBuffer().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            ((samples.limit() - 1) % 640 until samples.limit() step 640).map { samples.get(it).toInt() }
        }
    }

    @Test
    fun should_stream_audio_since_wake_word_if_someone_keeps_talking() = runTest {
        assertEquals((30..72).toList(), streamedChunks(playsWakeSound = true, talks = true))
    }

    @Test
    fun should_only_stream_new_audio_after_wake_sound() = runTest {
        assertEquals((70..73).toList(), streamedChunks(playsWakeSound = true, talks = false))
    }

    @Test
    fun should_stream_audio_since_wake_word_without_wake_sound() = runTest {
        assertEquals((44..72).toList(), streamedChunks(playsWakeSound = false, talks = false))
    }

    @Test
    fun should_emit_stop_detected_for_stop_word() = runTest {
        val wakeWords = listOf(stubWakeWordWithId(id = "wake", wakeWord = "wake"))
        val stopWords = listOf(stubWakeWordWithId(id = "stop", wakeWord = "stop"))
        val voiceInput = createVoiceInput(
            wakeWord = object : StubWakeWord() {
                override fun detect(audio: ByteBuffer): List<String> = stopWords.map { it.id }
            },
            availableWakeWords = wakeWords,
            availableStopWords = stopWords
        )

        val result = voiceInput.start().first()
        assert(result is AudioResult.StopDetected)
    }
}