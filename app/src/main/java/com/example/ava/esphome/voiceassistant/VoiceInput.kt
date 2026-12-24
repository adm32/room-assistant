package com.example.ava.esphome.voiceassistant

import com.example.ava.esphome.microphone.Microphone
import com.example.ava.esphome.wakeword.WakeWord
import com.example.ava.settings.SettingState
import com.example.ava.wakewords.models.Sensitivity
import com.example.ava.wakewords.models.WakeWordWithId
import com.google.protobuf.ByteString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

private val MICROPHONE_RETRY_DELAY = 2.seconds

sealed class AudioResult {
    data class Audio(val audio: ByteString) : AudioResult()

    /** [keepsTalking] tells after a moment whether a command follows without a pause. */
    data class WakeDetected(
        val wakeWord: String,
        val keepsTalking: Deferred<Boolean> = CompletableDeferred(false)
    ) : AudioResult()
    class StopDetected() : AudioResult()
}

interface VoiceInput {
    /**
     * The list of wake words available for selection.
     */
    suspend fun getAvailableWakeWords(): List<WakeWordWithId>

    /**
     * The list of stop words available for selection.
     */
    suspend fun getAvailableStopWords(): List<WakeWordWithId>

    /**
     * The list of currently active wake words.
     */
    val activeWakeWords: SettingState<List<String>>

    /**
     * The list of currently active stop words.
     */
    val activeStopWords: SettingState<List<String>>

    /**
     * Whether the microphone is muted.
     */
    val muted: SettingState<Boolean>

    /**
     * Whether the microphone is currently streaming audio.
     */
    var isStreaming: Boolean

    /**
     * Starts listening to audio from the microphone for wake word detection and streaming.
     * If an active wake word or stop word is detected, emits [AudioResult.WakeDetected] or
     * [AudioResult.StopDetected] respectively. If [isStreaming] is true, [AudioResult.Audio] is
     * also emitted with the raw audio data. If someone keeps talking after a wake word, that begins
     * with the audio since the wake word.
     */
    fun start(): Flow<AudioResult>
}

class VoiceInputImpl(
    private val microphone: Flow<Microphone>,
    private val wakeWord: WakeWord,
    private val availableWakeWords: suspend () -> List<WakeWordWithId>,
    private val availableStopWords: suspend () -> List<WakeWordWithId>,
    override val activeWakeWords: SettingState<List<String>>,
    override val activeStopWords: SettingState<List<String>>,
    override val muted: SettingState<Boolean>,
    /** How easily the wake words are heard, stop words don't change. */
    private val sensitivity: Flow<Sensitivity> = flowOf(Sensitivity.NORMAL),
    /** Whether people hear a sound after the wake word. It shouldn't be streamed. */
    private val playsWakeSound: suspend () -> Boolean = { false },
    /** Emits when wake words were updated. */
    private val wakeWordUpdates: Flow<Any?> = flowOf(null),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : VoiceInput {
    private data class InputConfig(
        val microphone: Microphone,
        val activeWakeWords: Map<String, WakeWordWithId>,
        val activeStopWords: Map<String, WakeWordWithId>
    )

    private val _isStreaming = AtomicBoolean(false)
    override var isStreaming: Boolean
        get() = _isStreaming.get()
        set(value) = _isStreaming.set(value)

    override suspend fun getAvailableWakeWords() = availableWakeWords()
    override suspend fun getAvailableStopWords() = availableStopWords()

    private val currentInput = combine(
        microphone,
        activeWakeWords,
        activeStopWords,
        sensitivity,
        wakeWordUpdates
    ) { microphone, activeWakeWords, activeStopWords, sensitivity, _ ->
        InputConfig(
            microphone = microphone,
            activeWakeWords = getAvailableWakeWords().filter { it.id in activeWakeWords }
                .map { sensitivity.applyTo(it) }
                .associateBy { it.id },
            activeStopWords = getAvailableStopWords().filter { it.id in activeStopWords }
                .associateBy { it.id }
        )
    }

    override fun start() = muted.flatMapLatest { muted ->
        if (muted) emptyFlow()
        else currentInput.flatMapLatest { (microphone, wakeWords, stopWords) ->
            channelFlow {
                val wakeAudio = WakeAudio()
                val speech = SpeechAfterWakeWord()
                var keepsTalking = CompletableDeferred<Boolean>()
                while (isActive) {
                    val audio = microphone.read()
                    val chunk = ByteString.copyFrom(audio)
                    audio.rewind()
                    val wasStreaming = isStreaming
                    if (wasStreaming) {
                        val missed = wakeAudio.take()
                        if (!missed.isEmpty) send(AudioResult.Audio(missed))
                        send(AudioResult.Audio(chunk))
                    } else {
                        wakeAudio.add(chunk)
                    }
                    speech.add(chunk)?.let {
                        // Someone who paused waits for the wake sound before they speak
                        if (!it) wakeAudio.forget()
                        keepsTalking.complete(it)
                    }
                    // Always run audio through the models, even if not currently streaming, to keep
                    // their internal state up to date
                    wakeWord.detect(audio).forEach {
                        wakeWords[it]?.let { detected ->
                            if (!wasStreaming) wakeAudio.onDetected()
                            // Two wake words can be detected at once, they share the answer
                            if (!speech.isWaiting) {
                                keepsTalking = CompletableDeferred()
                                if (playsWakeSound()) speech.onDetected() else keepsTalking.complete(true)
                            }
                            send(AudioResult.WakeDetected(detected.wakeWord.wake_word, keepsTalking))
                        } ?: stopWords[it]?.let {
                            send(AudioResult.StopDetected())
                        }
                    }
                }
            }.onStart {
                microphone.start()
                wakeWord.setWakeWords(wakeWords.values.toList() + stopWords.values.toList())
            }.onCompletion {
                microphone.stop()
                wakeWord.clearWakeWords()
            }.retryWhen { error, _ ->
                // Android can take the microphone away at any time, for example for a call
                Timber.e(error, "Microphone failed, trying again")
                delay(MICROPHONE_RETRY_DELAY)
                true
            }.flowOn(dispatcher)
        }
    }
}