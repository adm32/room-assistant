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
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.nio.ByteBuffer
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
        streamFromWakeWord: Boolean = true,
        dispatcher: CoroutineDispatcher = Dispatchers.IO
    ) = VoiceInputImpl(
        microphone = flowOf(microphone),
        wakeWord = wakeWord,
        availableWakeWords = { availableWakeWords },
        availableStopWords = { availableStopWords },
        activeWakeWords = stubSettingState(activeWakeWords),
        activeStopWords = stubSettingState(activeStopWords),
        muted = muted,
        streamFromWakeWord = { streamFromWakeWord },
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

    /** Detects a wake word in the 3rd chunk, starts streaming at the 6th and collects 8 chunks. */
    private suspend fun streamedChunks(streamFromWakeWord: Boolean): List<Byte> {
        val wakeWord = stubWakeWordWithId(id = "wake", wakeWord = "wake")
        var chunk = 0
        lateinit var voiceInput: VoiceInputImpl
        voiceInput = createVoiceInput(
            microphone = object : StubMicrophone() {
                override fun read(): ByteBuffer {
                    if (++chunk == 6) voiceInput.isStreaming = true
                    return ByteBuffer.wrap(ByteArray(1280) { chunk.toByte() })
                }
            },
            wakeWord = object : StubWakeWord() {
                override fun detect(audio: ByteBuffer) =
                    if (audio.get(0).toInt() == 3) listOf("wake") else emptyList()
            },
            availableWakeWords = listOf(wakeWord),
            streamFromWakeWord = streamFromWakeWord
        )
        val streamed = mutableListOf<Byte>()
        voiceInput.start().filterIsInstance<AudioResult.Audio>().takeWhile {
            streamed += it.audio.toByteArray().toList()
            streamed.last() < 8
        }.collect()
        return streamed.distinct()
    }

    @Test
    fun should_stream_audio_since_wake_word() = runTest {
        assertEquals(listOf<Byte>(1, 2, 3, 4, 5, 6, 7, 8), streamedChunks(streamFromWakeWord = true))
    }

    @Test
    fun should_only_stream_new_audio_after_wake_sound() = runTest {
        assertEquals(listOf<Byte>(6, 7, 8), streamedChunks(streamFromWakeWord = false))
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