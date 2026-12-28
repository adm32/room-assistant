package com.example.ava.hub

import com.example.ava.esphome.Connected
import com.example.ava.esphome.voiceassistant.Listening
import com.example.ava.esphome.voiceassistant.Processing
import com.example.ava.esphome.voiceassistant.Responding
import com.example.ava.esphome.voiceassistant.SpokenWords
import com.example.ava.esphome.voiceassistant.VoiceError
import com.example.ava.esphome.voiceassistant.loudness
import com.example.ava.hub.AssistantPhase.HIDDEN
import com.example.ava.hub.AssistantPhase.LISTENING
import com.example.ava.hub.AssistantPhase.PROBLEM
import com.example.ava.hub.AssistantPhase.SPEAKING
import com.example.ava.hub.AssistantPhase.THINKING
import com.google.protobuf.ByteString
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssistantViewsTest {
    @Test
    fun should_show_what_the_assistant_does() {
        val words = SpokenWords("What time is it?", "Noon")
        assertEquals(AssistantView(), assistantView(Connected, words, false))
        assertEquals(AssistantView(LISTENING), assistantView(Connected, words, true))
        assertEquals(AssistantView(LISTENING), assistantView(Listening, words, false))
        assertEquals(AssistantView(THINKING, words.request), assistantView(Processing, words, false))
        assertEquals(AssistantView(SPEAKING, words.request, "Noon"), assistantView(Responding, words, false))
        assertEquals(AssistantView(PROBLEM, words.request, "No"), assistantView(VoiceError("No"), words, false))
        // only a sound is played
        assertEquals(AssistantView(), assistantView(Responding, SpokenWords(), false))
    }

    /** When each view was shown, in milliseconds. */
    private suspend fun TestScope.times(vararg views: Pair<Long, AssistantView>): List<Pair<Long, AssistantPhase>> {
        val shown = mutableListOf<Pair<Long, AssistantPhase>>()
        val start = testScheduler.currentTime
        flow {
            for ((wait, view) in views) {
                delay(wait)
                emit(view)
            }
        }.keepAnswers(testScheduler.timeSource).collect { shown += testScheduler.currentTime - start to it.phase }
        return shown
    }

    @Test
    fun should_leave_a_silent_answer_long_enough() = runTest {
        val answer = AssistantView(SPEAKING, "", "Done")
        assertEquals(
            listOf(100L to SPEAKING, 1900L to HIDDEN), times(100L to answer, 10L to AssistantView())
        )
    }

    @Test
    fun should_close_soon_after_a_spoken_answer() = runTest {
        val answer = AssistantView(SPEAKING, "", "It is noon")
        assertEquals(
            listOf(0L to SPEAKING, 6700L to HIDDEN), times(0L to answer, 6000L to AssistantView())
        )
    }

    @Test
    fun should_listen_again_at_once() = runTest {
        val answer = AssistantView(SPEAKING, "", "Which lamp do you mean?")
        assertEquals(
            listOf(0L to SPEAKING, 300L to LISTENING),
            times(0L to answer, 200L to AssistantView(), 100L to AssistantView(LISTENING))
        )
    }

    @Test
    fun should_measure_how_loud_a_voice_is() {
        fun tone(height: Double) = ByteString.copyFrom(ByteArray(2048) { i ->
            val sample = (sin(i / 2 * 2 * PI / 40) * height * Short.MAX_VALUE).toInt()
            (if (i % 2 == 0) sample else sample shr 8).toByte()
        })
        assertEquals(0f, loudness(ByteString.EMPTY))
        assertEquals(0f, loudness(tone(0.001)))
        assertTrue(loudness(tone(0.03)) in 0.3f..0.6f)
        assertEquals(1f, loudness(tone(0.9)))
    }
}
