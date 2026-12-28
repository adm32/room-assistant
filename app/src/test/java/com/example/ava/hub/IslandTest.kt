package com.example.ava.hub

import com.example.ava.esphome.voiceassistant.VoiceTimer
import com.example.ava.hub.ui.countdown
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class IslandTest {
    /** Sends each value after some milliseconds and tells when something came out. */
    private suspend fun <T, R> TestScope.times(vararg values: Pair<Long, T>, change: Flow<T>.() -> Flow<R>): List<Pair<Long, R>> {
        val shown = mutableListOf<Pair<Long, R>>()
        val start = testScheduler.currentTime
        flow {
            for ((wait, value) in values) {
                delay(wait)
                emit(value)
            }
        }.change().collect { shown += testScheduler.currentTime - start to it }
        return shown
    }

    @Test
    fun should_count_down() {
        assertEquals("0:00", countdown(0))
        assertEquals("0:01", countdown(1))
        assertEquals("4:32", countdown(272_000))
        assertEquals("1:05:09", countdown(3_909_000))
    }

    @Test
    fun should_show_each_kind_of_timer() {
        val running = VoiceTimer.Running("1", "Tea", 5.minutes, Instant.fromEpochMilliseconds(90_000)).forIsland()
        assertEquals(IslandTimer("Tea", 300_000, endsAt = 90_000), running)
        assertEquals(60_000, running.leftAt(30_000))
        assertEquals(0, running.leftAt(100_000))
        assertFalse(running.isRinging)
        val paused = VoiceTimer.Paused("1", "", 5.minutes, 20.seconds).forIsland()
        assertEquals(20_000, paused.leftAt(1))
        assertFalse(paused.isRinging)
        assertTrue(VoiceTimer.Ringing("1", "", 5.minutes).forIsland().isRinging)
    }

    @Test
    fun should_show_the_song_that_plays() {
        val here = HubMedia("Here")
        val there = HubMedia("There")
        assertEquals(here, songOf(here, there))
        assertEquals(there.copy(isPlaying = true), songOf(here, there.copy(isPlaying = true)))
        assertEquals(here.copy(isPlaying = true), songOf(here.copy(isPlaying = true), there.copy(isPlaying = true)))
        assertEquals(there, songOf(HubMedia(), there))
        assertEquals(null, songOf(null, null))
    }

    @Test
    fun should_keep_a_paused_song_for_a_while() = runTest {
        val song = HubMedia("Song", isPlaying = true)
        val paused = song.copy(isPlaying = false)
        assertEquals(
            listOf(0L to null, 100L to song, 200L to paused, 60_200L to null),
            times(0L to paused, 100L to song, 100L to paused) { whilePlayed() }
        )
        assertEquals(listOf(0L to song, 5L to null), times(0L to song, 5L to null) { whilePlayed() })
    }

    @Test
    fun should_tell_about_the_charger_and_an_empty_battery() = runTest {
        assertEquals(
            listOf(0L to null, 100L to IslandCharge(40, true), 4100L to null, 5100L to null, 6100L to null),
            times(
                0L to Battery(40, false), 100L to Battery(40, true), 5000L to Battery(41, true), 1000L to Battery(41, false)
            ) { notices() }
        )
        assertEquals(
            listOf(0L to null, 10L to IslandCharge(15, false), 4010L to null, 5010L to null),
            times(0L to Battery(16, false), 10L to Battery(15, false), 5000L to Battery(14, false)) { notices() }
        )
    }

    @Test
    fun should_know_what_the_power_button_means() {
        assertEquals(AfterOff.SHOW_LINES, afterScreenOff(null, isWanted = true))
        assertEquals(AfterOff.STAY_OFF, afterScreenOff(null, isWanted = false))
        assertEquals(AfterOff.SHOW_ALL, afterScreenOff(10.seconds, isWanted = true))
        assertEquals(AfterOff.STAY_OFF, afterScreenOff(1.seconds, isWanted = true))
    }

    @Test
    fun should_be_faint_in_the_dark_and_bright_in_the_sun() {
        val steps = listOf(0f, 5f, 50f, 200f, 1000f, 20_000f).map { brightnessFor(it) }
        assertEquals(steps.sorted(), steps)
        assertEquals(0.03f, steps.first())
        assertEquals(6, steps.distinct().size)
    }
}
