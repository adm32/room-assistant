package com.example.ava

import com.example.ava.wakewords.microwakeword.WakeWordTrigger
import org.junit.Test
import kotlin.test.assertEquals

class WakeWordTriggerTest {
    private fun detections(vararg probabilities: Float, trigger: WakeWordTrigger = WakeWordTrigger(0.8f, 2, ignored = 0)) =
        probabilities.count { trigger.add(it) }

    @Test
    fun should_detect_a_wake_word_once() {
        assertEquals(1, detections(0f, 0f, 0.9f, 1f, 1f, 1f, 0.9f, 0.2f, 0f, 0f))
    }

    @Test
    fun should_not_detect_it_again_after_a_short_dip() {
        assertEquals(1, detections(0f, 0f, 1f, 1f, 0.6f, 0.6f, 1f, 1f, 0f, 0f))
    }

    @Test
    fun should_detect_the_next_one() {
        assertEquals(2, detections(1f, 1f, 1f, 0f, 0f, 1f, 1f, 1f))
    }

    @Test
    fun should_ignore_the_first_second() {
        assertEquals(0, detections(*FloatArray(33) { 1f }, 0f, 0f, trigger = WakeWordTrigger(0.8f, 2)))
        assertEquals(1, detections(*FloatArray(33), 1f, 1f, trigger = WakeWordTrigger(0.8f, 2)))
    }

    @Test
    fun should_need_the_whole_window() {
        assertEquals(0, detections(1f))
        assertEquals(0, detections(0f, 1f, 0f, 1f, 0f))
    }

    /** Says something that is as much like the wake word as [first], and after [pause] seconds [second]. */
    private fun saidTwice(first: Float, second: Float, pause: Double) =
        detections(0f, 0f, first, first, first, *FloatArray((pause / 0.03).toInt()), second, second, second, 0f, 0f)

    @Test
    fun should_hear_it_the_second_time_if_it_was_nearly_heard() {
        assertEquals(0, saidTwice(0.7f, 0.5f, pause = 1.0))
        assertEquals(1, saidTwice(0.7f, 0.7f, pause = 1.0))
        assertEquals(1, saidTwice(0.7f, 0.7f, pause = 5.0))
        assertEquals(0, saidTwice(0.7f, 0.7f, pause = 7.0))
        assertEquals(0, saidTwice(0.7f, 0.7f, pause = 0.2)) // that is still the same word
        assertEquals(0, saidTwice(0.6f, 0.7f, pause = 1.0))
    }

    @Test
    fun should_not_be_easier_after_a_detection() {
        assertEquals(1, saidTwice(0.9f, 0.7f, pause = 1.0))
        assertEquals(2, saidTwice(0.9f, 0.9f, pause = 1.0))
    }

    @Test
    fun should_keep_the_highest_score() {
        val trigger = WakeWordTrigger(0.8f, 1, ignored = 0)
        detections(0f, 0.4f, 0.7f, 0.5f, 0f, 0.1f, trigger = trigger)
        assertEquals(0.7f, trigger.takeScore()!!, 0.001f)
        detections(0f, 0f, trigger = trigger)
        assertEquals(null, trigger.takeScore())
    }
}
