package com.example.ava.esphome.voiceassistant

import android.Manifest
import androidx.annotation.RequiresPermission
import com.example.ava.esphome.Connected
import com.example.ava.esphome.Disconnected
import com.example.ava.esphome.EspHomeState
import com.example.ava.esphome.voiceassistant.VoiceTimer.Companion.timerFromEvent
import com.example.esphomeproto.api.VoiceAssistantAnnounceRequest
import com.example.esphomeproto.api.VoiceAssistantConfigurationRequest
import com.example.esphomeproto.api.VoiceAssistantEventResponse
import com.example.esphomeproto.api.VoiceAssistantExternalWakeWord
import com.example.esphomeproto.api.VoiceAssistantSetConfiguration
import com.example.esphomeproto.api.VoiceAssistantTimerEvent
import com.example.esphomeproto.api.VoiceAssistantTimerEventResponse
import com.example.esphomeproto.api.voiceAssistantConfigurationResponse
import com.example.esphomeproto.api.voiceAssistantWakeWord
import com.google.protobuf.MessageLite
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private val KEEPS_TALKING_TIMEOUT = 1.seconds

data object Listening : EspHomeState
data object Responding : EspHomeState
data object Processing : EspHomeState

data class VoiceError(val message: String) : EspHomeState

class VoiceAssistant(
    coroutineContext: CoroutineContext,
    val voiceInput: VoiceInput,
    val voiceOutput: VoiceOutput,
    private val quietAfterCommands: suspend () -> Boolean = { false },
    /** Gets the wake words that Home Assistant has itself, which can be none. */
    private val onWakeWordsOffered: suspend (List<VoiceAssistantExternalWakeWord>) -> Unit = {},
) : AutoCloseable {
    private val scope = CoroutineScope(
        coroutineContext + Job(coroutineContext.job) + CoroutineName("${this.javaClass.simpleName} Scope")
    )
    private val isConnected = MutableStateFlow(false)
    private val subscription = MutableSharedFlow<MessageLite>()
    private val _state = MutableStateFlow<EspHomeState>(Disconnected)
    val state = _state.asStateFlow()
    private val _words = MutableStateFlow(SpokenWords())
    val words = _words.asStateFlow()
    private val _isWaking = MutableStateFlow(false)

    /** Whether it heard its name but doesn't listen yet, because its sound is played first. */
    val isWaking = _isWaking.asStateFlow()

    /** How loud somebody speaks while it listens, from 0 to 1. */
    @Volatile
    var level = 0f
        private set

    private var pipeline: VoicePipeline? = null
    private var announcement: Announcement? = null
    private val _pendingTimers = MutableStateFlow<Map<String, VoiceTimer>>(emptyMap())
    private val _ringingTimer = MutableStateFlow<VoiceTimer?>(null)

    val allTimers = combine(_pendingTimers, _ringingTimer) { pending, ringing ->
        listOfNotNull(ringing) + pending.values.sorted()
    }

    private val isRinging: Boolean
        get() = _ringingTimer.value != null

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start() {
        startVoiceInput()
    }

    fun subscribe() = subscription.asSharedFlow()

    fun wakeAssistant() {
        scope.launch { doWakeAssistant() }
    }

    fun stopAssistant() {
        scope.launch { doStopAssistant() }
    }

    fun stopTimer() {
        doStopTimer()
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun startVoiceInput() = isConnected
        .flatMapLatest { isConnected ->
            if (isConnected) voiceInput.start() else emptyFlow()
        }
        .onEach {
            handleAudioResult(audioResult = it)
        }
        .launchIn(scope)

    suspend fun onConnected() {
        isConnected.value = true
        resetState()
    }

    suspend fun onDisconnected() {
        isConnected.value = false
        resetState(Disconnected)
        voiceOutput.unDuck()
    }

    suspend fun handleMessage(message: MessageLite) {
        when (message) {
            is VoiceAssistantConfigurationRequest -> {
                subscription.emit(voiceAssistantConfigurationResponse {
                    availableWakeWords += voiceInput.getAvailableWakeWords().map {
                        voiceAssistantWakeWord {
                            id = it.id
                            wakeWord = it.wakeWord.wake_word
                            trainedLanguages += it.wakeWord.trained_languages.toList()
                        }
                    }
                    activeWakeWords += voiceInput.activeWakeWords.get()
                    maxActiveWakeWords = 2
                })
                // Home Assistant doesn't wait for long, and downloading them can take a while
                scope.launch { onWakeWordsOffered(message.externalWakeWordsList) }
            }

            is VoiceAssistantSetConfiguration -> {
                val availableWakeWords = voiceInput.getAvailableWakeWords()
                val activeWakeWords =
                    message.activeWakeWordsList.filter { availableWakeWords.any { wakeWord -> wakeWord.id == it } }
                Timber.d("Setting active wake words: $activeWakeWords")
                if (activeWakeWords.isNotEmpty()) {
                    voiceInput.activeWakeWords.set(activeWakeWords)
                }
                val ignoredWakeWords =
                    message.activeWakeWordsList.filter { !activeWakeWords.contains(it) }
                if (ignoredWakeWords.isNotEmpty())
                    Timber.w("Ignoring wake words: $ignoredWakeWords")
            }

            is VoiceAssistantAnnounceRequest -> handleAnnouncement(
                startConversation = message.startConversation,
                mediaId = message.mediaId,
                text = message.text,
                preannounceId = message.preannounceMediaId
            )

            is VoiceAssistantEventResponse ->
                pipeline?.handleEvent(message) ?: Timber.w("No pipeline to handle event: $message")

            is VoiceAssistantTimerEventResponse -> handleTimerMessage(message)
        }
    }

    private suspend fun handleTimerMessage(event: VoiceAssistantTimerEventResponse) {
        Timber.d("Timer event: ${event.eventType}")
        val timer = timerFromEvent(event, Clock.System)
        when (event.eventType) {
            VoiceAssistantTimerEvent.VOICE_ASSISTANT_TIMER_STARTED, VoiceAssistantTimerEvent.VOICE_ASSISTANT_TIMER_UPDATED -> {
                _pendingTimers.update { it + (timer.id to timer) }
            }

            VoiceAssistantTimerEvent.VOICE_ASSISTANT_TIMER_CANCELLED -> {
                _pendingTimers.update { it - timer.id }
            }

            VoiceAssistantTimerEvent.VOICE_ASSISTANT_TIMER_FINISHED -> {
                // Remove the timer now and stash it into _ringingTimer to avoid
                // race conditions if several timers finish at the same time.
                val wasNotRinging = !isRinging
                _pendingTimers.update { it - timer.id }
                _ringingTimer.update { timer }

                if (wasNotRinging) playTimerSound()
            }

            VoiceAssistantTimerEvent.UNRECOGNIZED -> {}
        }
    }

    private suspend fun handleAnnouncement(
        startConversation: Boolean,
        mediaId: String,
        text: String,
        preannounceId: String
    ) {
        resetState()
        _words.value = SpokenWords(reply = text)
        announcement = Announcement(
            scope = scope,
            voiceOutput = voiceOutput,
            sendMessage = { subscription.emit(it) },
            stateChanged = { _state.value = it },
            ended = { onTtsFinished(it) }
        ).apply {
            voiceOutput.duck()
            announce(mediaId, preannounceId, startConversation)
        }
    }

    private suspend fun handleAudioResult(audioResult: AudioResult) {
        when (audioResult) {
            is AudioResult.Audio -> {
                level = loudness(audioResult.audio)
                pipeline?.processMicAudio(audioResult.audio)
            }

            is AudioResult.WakeDetected ->
                onWakeDetected(audioResult)

            is AudioResult.StopDetected ->
                onStopDetected()
        }
    }

    private suspend fun onWakeDetected(wake: AudioResult.WakeDetected) {
        // Allow using the wake word to stop the timer.
        // TODO: Should the assistant also wake?
        if (isRinging) {
            doStopTimer()
        } else {
            doWakeAssistant(wake.wakeWord) {
                // It stays unknown if the microphone was stopped
                withTimeoutOrNull(KEEPS_TALKING_TIMEOUT) { wake.keepsTalking.await() } ?: false
            }
        }
    }

    private suspend fun onStopDetected() {
        if (isRinging) {
            doStopTimer()
        } else {
            doStopAssistant()
        }
    }

    private suspend fun doWakeAssistant(
        wakeWordPhrase: String = "",
        isContinueConversation: Boolean = false,
        keepsTalking: suspend () -> Boolean = { false }
    ) {
        // Multiple wake detections from the same wake word can be triggered
        // so ensure the assistant is only woken once. Currently this is
        // achieved by creating a pipeline in the Listening state
        // on the first wake detection and checking for that here.
        if (pipeline?.state == Listening) return

        Timber.d("Wake assistant")
        val interruptsRun = pipeline?.isRunning == true
        resetState()
        val newPipeline = createPipeline(interruptsRun, isFollowUp = isContinueConversation)
        pipeline = newPipeline
        if (isContinueConversation) {
            newPipeline.start()
            return
        }
        _words.value = SpokenWords()
        _isWaking.value = true
        voiceOutput.duck()
        if (keepsTalking()) {
            // No wake sound, it would drown out the first words
            if (pipeline === newPipeline) newPipeline.start(wakeWordPhrase)
        } else if (pipeline === newPipeline) {
            // Start streaming audio only after the wake sound has finished
            voiceOutput.playWakeSound {
                scope.launch { if (pipeline === newPipeline) newPipeline.start(wakeWordPhrase) }
            }
        }
    }

    private fun createPipeline(interruptsRun: Boolean, isFollowUp: Boolean) = VoicePipeline(
        scope = scope,
        voiceOutput = voiceOutput,
        sendMessage = { subscription.emit(it) },
        listeningChanged = {
            if (it) voiceOutput.duck()
            voiceInput.isStreaming = it
        },
        stateChanged = {
            _state.value = it
            _isWaking.value = false
        },
        ended = { onTtsFinished(it) },
        quietAfterCommands = quietAfterCommands,
        interruptsRun = interruptsRun,
        isFollowUp = isFollowUp,
        wordsChanged = { _words.value = it }
    )

    private suspend fun doStopAssistant() {
        // Ignore the stop request if the assistant is idle or currently streaming
        // microphone audio as there's either nothing to stop or the stop word was
        // used incidentally as part of the voice command.
        val state = _state.value
        if (state is Connected || state is Listening) return
        Timber.d("Stop assistant")
        resetState()
        voiceOutput.unDuck()
    }

    private fun doStopTimer() {
        Timber.d("Stop timer")
        if (isRinging) {
            _ringingTimer.update { null }
            voiceOutput.stopTTS()
            voiceOutput.unDuck()
        }
    }

    private suspend fun onTtsFinished(continueConversation: Boolean) {
        Timber.d("TTS finished")
        if (continueConversation) {
            Timber.d("Continuing conversation")
            doWakeAssistant(isContinueConversation = true)
        } else if (isRinging) {
            // The timer finished in the meantime, its sound may have been stopped with the reply
            playTimerSound()
        } else {
            // Lets other apps play at their normal volume again, also if nothing was spoken
            voiceOutput.stopTTS()
            voiceOutput.unDuck()
        }
    }

    private suspend fun playTimerSound() {
        voiceOutput.duck()
        voiceOutput.playTimerFinishedSound { repeat ->
            scope.launch { onTimerSoundFinished(repeat) }
        }
    }

    private suspend fun onTimerSoundFinished(repeat: Boolean) {
        delay(1000)
        if (isRinging) {
            if (repeat) {
                voiceOutput.playTimerFinishedSound {
                    scope.launch { onTimerSoundFinished(it) }
                }
            } else {
                doStopTimer()
            }
        } else {
            voiceOutput.unDuck()
        }
    }

    private suspend fun resetState(newState: EspHomeState = Connected) {
        pipeline?.stop()
        pipeline = null
        announcement?.stop()
        announcement = null
        _ringingTimer.update { null }
        voiceInput.isStreaming = false
        voiceOutput.stopTTS()
        _isWaking.value = false
        level = 0f
        _state.value = newState
    }

    override fun close() {
        scope.cancel()
        voiceOutput.close()
    }
}