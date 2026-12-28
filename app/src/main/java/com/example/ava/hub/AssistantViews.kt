package com.example.ava.hub

import com.example.ava.esphome.EspHomeState
import com.example.ava.esphome.voiceassistant.Listening
import com.example.ava.esphome.voiceassistant.Processing
import com.example.ava.esphome.voiceassistant.Responding
import com.example.ava.esphome.voiceassistant.SpokenWords
import com.example.ava.esphome.voiceassistant.VoiceAssistant
import com.example.ava.esphome.voiceassistant.VoiceError
import com.example.ava.hub.AssistantPhase.HIDDEN
import com.example.ava.hub.AssistantPhase.LISTENING
import com.example.ava.hub.AssistantPhase.PROBLEM
import com.example.ava.hub.AssistantPhase.SPEAKING
import com.example.ava.hub.AssistantPhase.THINKING
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val STAYS_AT_LEAST = 1800.milliseconds
private val STAYS_AT_MOST = 7.seconds
private val STAYS_PER_LETTER = 45.milliseconds
private val STAYS_AFTERWARDS = 700.milliseconds

/** What the assistant looks like while it runs. */
fun VoiceAssistant.views(): Flow<AssistantView> =
    combine(state, words, isWaking, ::assistantView).distinctUntilChanged().keepAnswers()

internal fun assistantView(state: EspHomeState, words: SpokenWords, isWaking: Boolean) = when {
    state is Listening -> AssistantView(LISTENING)
    state is Processing -> AssistantView(THINKING, words.request)
    state is VoiceError -> AssistantView(PROBLEM, words.request, state.message)
    // an announcement can be only a sound
    state is Responding && words.reply.isNotBlank() -> AssistantView(SPEAKING, words.request, words.reply)
    isWaking -> AssistantView(LISTENING)
    else -> AssistantView()
}

/** Leaves an answer long enough to read it, also if it isn't spoken or stops early. */
internal fun Flow<AssistantView>.keepAnswers(time: TimeSource = TimeSource.Monotonic): Flow<AssistantView> {
    var answer: AssistantView? = null
    var since: TimeMark = time.markNow()
    return transformLatest { view ->
        val shown = answer
        if (view.phase == HIDDEN && shown != null) {
            val reading = (STAYS_PER_LETTER * shown.answer.length).coerceIn(STAYS_AT_LEAST, STAYS_AT_MOST)
            delay((reading - since.elapsedNow()).coerceAtLeast(STAYS_AFTERWARDS))
        }
        if (view.phase == SPEAKING || view.phase == PROBLEM) {
            if (view != shown) since = time.markNow()
            answer = view
        } else answer = null
        emit(view)
    }
}
