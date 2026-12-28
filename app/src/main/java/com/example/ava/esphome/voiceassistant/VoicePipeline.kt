package com.example.ava.esphome.voiceassistant

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.example.ava.esphome.Connected
import com.example.ava.esphome.EspHomeState
import com.example.esphomeproto.api.VoiceAssistantEvent
import com.example.esphomeproto.api.VoiceAssistantEventResponse
import com.example.esphomeproto.api.voiceAssistantAnnounceFinished
import com.example.esphomeproto.api.voiceAssistantAudio
import com.example.esphomeproto.api.voiceAssistantRequest
import com.google.protobuf.ByteString
import com.google.protobuf.MessageLite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.time.Duration.Companion.seconds

// Home Assistant normally answers at once. Without an answer the assistant would listen forever.
internal val START_TIMEOUT = 10.seconds

/** The errors of Home Assistant when it hears nobody speak. */
private val SAID_NOTHING = setOf("stt-no-text-recognized", "timeout")

/**
 * Tracks the state of a voice pipeline run.
 */
@OptIn(UnstableApi::class)
class VoicePipeline(
    private val scope: CoroutineScope,
    private val voiceOutput: VoiceOutput,
    private val sendMessage: suspend (MessageLite) -> Unit,
    private val listeningChanged: (listening: Boolean) -> Unit,
    private val stateChanged: (state: EspHomeState) -> Unit,
    private val ended: suspend (continueConversation: Boolean) -> Unit,
    /** Whether to stay quiet if the reply only says that a command was carried out. */
    private val quietAfterCommands: suspend () -> Boolean = { false },
    /** Whether this interrupts another run, which Home Assistant then still reports the end of. */
    private val interruptsRun: Boolean = false,
    /** Whether it only listens in case there is more to say, so that silence is no error. */
    private val isFollowUp: Boolean = false,
    /** Gets what was understood and the reply as soon as they are known. */
    private val wordsChanged: (SpokenWords) -> Unit = {}
) {
    private var continueConversation = false
    private val micAudioBuffer = ArrayDeque<ByteString>()
    var isRunning = false
        private set
    private var isFinished = false
    private var startTimeout: Job? = null
    private var ttsStreamUrl: String? = null
    private var ttsPlayed = false
    private var request = ""
    private var stayQuiet = false

    private var _state: EspHomeState = Listening
    val state get() = _state

    /**
     * Requests that a new pipeline run be started.
     * Calls the stateChanged and listeningChanged callbacks with the initial state.
     */
    suspend fun start(wakeWordPhrase: String = "") {
        stateChanged(state)
        listeningChanged(state == Listening)
        startTimeout = scope.launch {
            delay(START_TIMEOUT)
            startTimeout = null
            sendMessage(voiceAssistantRequest { start = false })
            onError("no-answer", "Home Assistant didn't answer")
        }
        sendMessage(voiceAssistantRequest {
            start = true
            this.wakeWordPhrase = wakeWordPhrase
        })
    }

    suspend fun stop() {
        val state = _state
        if (state is Responding) {
            voiceOutput.stopTTS()
            sendMessage(voiceAssistantAnnounceFinished { })
        } else if (isRunning) {
            sendMessage(voiceAssistantRequest { start = false })
        }
        startTimeout?.cancel()
        startTimeout = null
        isRunning = false
        isFinished = true
        ttsPlayed = false
        continueConversation = false
        micAudioBuffer.clear()
        updateState(Connected)
    }

    /**
     * Handles a new voice assistant event, updating state and TTS playback as required..
     */
    suspend fun handleEvent(voiceEvent: VoiceAssistantEventResponse) {
        if (voiceEvent.eventType != VoiceAssistantEvent.VOICE_ASSISTANT_RUN_START) {
            val isFromInterruptedRun = interruptsRun && !isRunning &&
                    voiceEvent.eventType != VoiceAssistantEvent.VOICE_ASSISTANT_ERROR
            if (isFinished || isFromInterruptedRun) {
                Timber.d("Ignoring event of an earlier run: ${voiceEvent.eventType}")
                return
            }
        }
        when (voiceEvent.eventType) {
            VoiceAssistantEvent.VOICE_ASSISTANT_RUN_START -> {
                // From this point microphone audio can be sent
                startTimeout?.cancel()
                startTimeout = null
                isRunning = true
                isFinished = false
                continueConversation = false
                ttsPlayed = false
                request = ""
                stayQuiet = false
                wordsChanged(SpokenWords())
                // Prepare TTS playback
                ttsStreamUrl = voiceEvent.dataList.firstOrNull { data -> data.name == "url" }?.value
                // Init the player early so it gains system audio focus, this ducks any
                // background audio whilst the microphone is capturing voice
                voiceOutput.duck()
                updateState(Listening)
            }

            VoiceAssistantEvent.VOICE_ASSISTANT_STT_VAD_END, VoiceAssistantEvent.VOICE_ASSISTANT_STT_END -> {
                // Received after the user has finished speaking
                voiceEvent.dataList.firstOrNull { data -> data.name == "text" }?.value?.let {
                    request = it
                    wordsChanged(SpokenWords(request))
                }
                updateState(Processing)
            }

            VoiceAssistantEvent.VOICE_ASSISTANT_INTENT_PROGRESS -> {
                // If the pipeline supports TTS streaming it is started here
                if (voiceEvent.dataList.firstOrNull { data -> data.name == "tts_start_streaming" }?.value == "1") {
                    ttsStreamUrl?.let {
                        ttsPlayed = true
                        voiceOutput.playTTS(it) { scope.launch { fireEnded() } }
                    }
                }
            }

            VoiceAssistantEvent.VOICE_ASSISTANT_INTENT_END -> {
                // Get whether a further response is required from the user and
                // therefore a new pipeline should be started when this one ends
                if (voiceEvent.dataList.firstOrNull { data -> data.name == "continue_conversation" }?.value == "1") {
                    continueConversation = true
                }
            }

            VoiceAssistantEvent.VOICE_ASSISTANT_TTS_START -> {
                // TTS response is being generated
                val reply = voiceEvent.dataList.firstOrNull { data -> data.name == "text" }?.value ?: ""
                wordsChanged(SpokenWords(request, reply))
                updateState(Responding)
                if (isErrorReport(reply)) return onError("reply", reply)
                stayQuiet = !continueConversation && isConfirmation(reply, request) && quietAfterCommands()
            }

            VoiceAssistantEvent.VOICE_ASSISTANT_TTS_END -> {
                // If the pipeline doesn't support TTS streaming, play the complete TTS response now
                if (!ttsPlayed && !stayQuiet) {
                    voiceEvent.dataList.firstOrNull { data -> data.name == "url" }?.value?.let {
                        ttsPlayed = true
                        voiceOutput.playTTS(it) { scope.launch { fireEnded() } }
                    }
                }
            }

            VoiceAssistantEvent.VOICE_ASSISTANT_RUN_END -> {
                // If playback was never started, fire the ended callback,
                // otherwise it will/was fired when playback finished
                if (!ttsPlayed)
                    fireEnded()
            }

            VoiceAssistantEvent.VOICE_ASSISTANT_ERROR -> {
                val code = voiceEvent.dataList.firstOrNull { it.name == "code" }?.value ?: "unknown"
                val message = voiceEvent.dataList.firstOrNull { it.name == "message" }?.value
                    ?: "Unknown error"
                onError(code, message)
            }

            else -> {
                Timber.d("Unhandled voice assistant event: ${voiceEvent.eventType}")
            }
        }
    }

    private suspend fun onError(code: String, message: String) {
        if (isFollowUp && code in SAID_NOTHING) {
            Timber.d("Nothing more to say")
            return fireEnded()
        }
        Timber.w("Voice assistant error ($code): $message")
        updateState(VoiceError(message))
        // The run ends after the sound, not when Home Assistant reports its end
        ttsPlayed = true
        voiceOutput.playErrorSound {
            scope.launch { fireEnded() }
        }
    }

    private suspend fun fireEnded() {
        // Stash the value here as it will be reset by the call to stop()
        val continueConversation = this.continueConversation
        stop()
        ended(continueConversation)
    }

    /**
     * Updates the state of the pipeline and calls the listeningChanged callback
     * if the state has changed from or to Listening.
     */
    private fun updateState(state: EspHomeState) {
        if (state != _state) {
            val oldState = _state
            _state = state
            stateChanged(state)
            // Started listening
            if (state == Listening)
                listeningChanged(true)
            // Stopped listening
            else if (oldState == Listening)
                listeningChanged(false)
        }
    }

    /**
     * If the pipeline is not in the Listening state, drops the microphone audio.
     * Else either buffers the audio internally if the pipeline is not yet ready,
     * or sends any buffered audio and the new audio.
     */
    suspend fun processMicAudio(audio: ByteString) {
        if (_state != Listening)
            return
        if (!isRunning) {
            micAudioBuffer.add(audio)
        } else {
            while (micAudioBuffer.isNotEmpty()) {
                sendMessage(voiceAssistantAudio { data = micAudioBuffer.removeFirst() })
            }
            sendMessage(voiceAssistantAudio { data = audio })
        }
    }
}