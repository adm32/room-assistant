package com.example.ava.leds

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Test
import java.io.IOException
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class LedStripTest {
    private class FakeLink(
        var failures: Int = 0,
        val error: Exception = IOException("Test failure")
    ) : LedLink {
        val sent = mutableListOf<List<String>>()
        override var isConnected = false
        var isHurrying = false
        var stall = Duration.ZERO

        override suspend fun send(commands: List<ByteArray>, pause: Duration) {
            isConnected = true
            if (failures > 0) {
                failures--
                throw error
            }
            sent += commands.map { it.hex() }
            delay(pause * commands.size + stall)
            stall = Duration.ZERO
        }

        override fun hurry(isHurrying: Boolean) {
            this.isHurrying = isHurrying
        }

        override fun close() {
            isConnected = false
        }
    }

    private val model = LedModel.forName("ELK-BLEDOM")!!
    private val red = LedState(on = true, green = 0f, blue = 0f)
    private val blue = LedState(on = true, red = 0f, green = 0f)

    private fun LedState.commands() = model.commands(this).map { it.hex() }

    private fun testStrip(link: FakeLink, block: suspend TestScope.(LedStrip) -> Unit) = runTest {
        LedStrip(coroutineContext, model, link, timeSource = testTimeSource).use { block(it) }
    }

    @Test
    fun should_send_state() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            assertEquals(listOf(red.commands()), link.sent)
            assertEquals(red, strip.state.value)
        }
    }

    @Test
    fun should_send_only_what_changes() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            strip.set(blue)
            advanceTimeBy(1.seconds)
            strip.set(blue.copy(brightness = 0.5f))
            advanceTimeBy(1.seconds)
            strip.set(blue.copy(on = false))
            advanceTimeBy(1.seconds)
            strip.set(blue)
            advanceTimeBy(1.seconds)
            val all = blue.commands()
            assertEquals(
                listOf(
                    red.commands(), listOf(all[1]), listOf(blue.copy(brightness = 0.5f).commands()[2]),
                    blue.copy(on = false).commands(), all
                ),
                link.sent
            )
        }
    }

    @Test
    fun should_send_everything_after_connecting_again() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            link.isConnected = false
            strip.set(blue)
            advanceTimeBy(1.seconds)
            assertEquals(listOf(red.commands(), blue.commands()), link.sent)
        }
    }

    private fun color(blue: Float, onShown: () -> Unit = {}) =
        FollowedColor(0f, 0f, blue, 20.milliseconds, onShown)

    @Test
    fun should_follow_colors_and_go_back() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            link.sent.clear()
            var shown = 0
            repeat(100) {
                strip.follow(color(it / 100f) { shown++ })
                advanceTimeBy(10.milliseconds)
            }
            advanceTimeBy(100.milliseconds)
            // Every second one and the last, because the strip needs 20 ms for each, and never the
            // other commands
            assertEquals(51, shown, "colours shown")
            assertEquals(true, link.sent.all { it.size == 1 })
            assertEquals(true, link.isHurrying)
            assertEquals(red, strip.state.value)
            assertEquals(red.copy(red = 0f, green = 0f, blue = 0.99f), strip.shownState)

            link.sent.clear()
            advanceTimeBy(FOLLOW_TIMEOUT + 1.seconds)
            assertEquals(listOf(listOf(red.commands()[1])), link.sent)
            assertEquals(red, strip.shownState)
            assertEquals(false, link.isHurrying)
        }
    }

    @Test
    fun should_not_fall_behind_when_colors_repeat() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            link.sent.clear()
            var shown = 0
            repeat(10) {
                strip.follow(color(0.5f) { shown++ })
                advanceTimeBy(30.milliseconds)
            }
            assertEquals(10, shown, "colours shown")
            assertEquals(true, link.sent.all { it.size == 1 })
        }
    }

    @Test
    fun should_not_follow_while_off() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            strip.follow(color(1f))
            advanceTimeBy(100.milliseconds)
            strip.set(red.copy(on = false))
            advanceTimeBy(1.seconds)
            link.sent.clear()
            strip.follow(color(0.5f))
            advanceTimeBy(1.seconds)
            assertEquals(emptyList(), link.sent)
            assertEquals(red.copy(on = false), strip.shownState)
        }
    }

    @Test
    fun should_go_on_following_after_errors() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            link.sent.clear()
            link.failures = 1
            strip.follow(color(0.2f))
            advanceTimeBy(100.milliseconds)
            strip.follow(color(1f))
            advanceTimeBy(2.seconds)
            assertEquals(listOf(blue.commands()), link.sent)
        }
    }

    @Test
    fun should_count_chosen_colors() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            val choices = strip.colorChoices
            strip.set(red.copy(on = false))
            strip.set(red.copy(brightness = 0.5f, green = 0.01f))
            strip.follow(color(1f))
            advanceTimeBy(1.seconds)
            assertEquals(choices, strip.colorChoices)
            strip.set(blue)
            assertEquals(choices + 1, strip.colorChoices)
        }
    }

    @Test
    fun should_survive_unexpected_errors() = FakeLink(3, IllegalStateException("Test failure")).let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(10.seconds)
            assertEquals(LedState(), strip.state.value)
            strip.set(blue)
            advanceTimeBy(1.seconds)
            assertEquals(listOf(blue.commands()), link.sent)
        }
    }

    @Test
    fun should_send_same_state_again() = FakeLink().let { link ->
        // The strip might have been changed or lost power in the meantime
        testStrip(link) { strip ->
            repeat(2) {
                strip.set(red)
                advanceTimeBy(1.seconds)
            }
            assertEquals(listOf(red.commands(), red.commands()), link.sent)
        }
    }

    @Test
    fun should_skip_outdated_states() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            strip.set(blue)
            advanceTimeBy(1.seconds)
            assertEquals(listOf(blue.commands()), link.sent)
        }
    }

    @Test
    fun should_retry() = FakeLink(failures = 2).let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(10.seconds)
            assertEquals(listOf(red.commands()), link.sent)
            assertEquals(red, strip.state.value)
        }
    }

    @Test
    fun should_restore_previous_state_when_unreachable() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(1.seconds)
            link.failures = 3
            strip.set(blue)
            assertEquals(blue, strip.state.value)
            advanceTimeBy(10.seconds)
            assertEquals(red, strip.state.value)
            assertEquals(listOf(red.commands()), link.sent)
        }
    }

    @Test
    fun should_go_back_to_last_state_at_start() = runTest {
        val link = FakeLink()
        LedStrip(coroutineContext, model, link, lastState = red).use { strip ->
            assertEquals(red, strip.state.value)
            strip.follow(color(1f)) // A film goes on at once
            advanceTimeBy(100.milliseconds)
            assertEquals(0, strip.colorChoices)
            advanceTimeBy(FOLLOW_TIMEOUT + 1.seconds)
            assertEquals(listOf(red.commands(), listOf(blue.commands()[1]), listOf(red.commands()[1])), link.sent)
        }
    }

    @Test
    fun should_not_touch_strip_that_was_off() = runTest {
        val link = FakeLink()
        val off = blue.copy(on = false)
        LedStrip(coroutineContext, model, link, lastState = off).use { strip ->
            advanceTimeBy(10.seconds)
            assertEquals(off, strip.state.value)
            assertEquals(emptyList(), link.sent)
        }
    }

    @Test
    fun should_keep_last_state_when_unreachable_at_start() = runTest {
        val link = FakeLink(failures = 3)
        LedStrip(coroutineContext, model, link, lastState = red).use { strip ->
            advanceTimeBy(10.seconds)
            assertEquals(red, strip.state.value)
            strip.follow(color(1f))
            advanceTimeBy(1.seconds)
            assertEquals(listOf(blue.commands()), link.sent)
        }
    }

    @Test
    fun should_remember_only_where_a_slider_stops() = runTest {
        val remembered = mutableListOf<LedState>()
        LedStrip(coroutineContext, model, FakeLink(), lastState = red, remember = { remembered += it }).use { strip ->
            advanceTimeBy(10.seconds)
            repeat(20) {
                strip.set(red.copy(brightness = (it + 1) / 20f - 0.01f))
                advanceTimeBy(100.milliseconds)
            }
            strip.follow(color(1f))
            advanceTimeBy(10.seconds)
            assertEquals(listOf(red.copy(brightness = 0.99f)), remembered)
            strip.set(red)
            advanceTimeBy(10.seconds)
            assertEquals(red, remembered.last())
        }
    }

    @Test
    fun should_go_on_when_state_cannot_be_remembered() = runTest {
        val remembered = mutableListOf<LedState>()
        var failures = 1
        LedStrip(coroutineContext, model, FakeLink(), remember = {
            if (failures-- > 0) throw IOException("Test failure")
            remembered += it
        }).use { strip ->
            strip.set(red)
            advanceTimeBy(5.seconds)
            strip.set(blue)
            advanceTimeBy(5.seconds)
            assertEquals(listOf(blue), remembered)
        }
    }

    private val flowing = red.withFlow(LedFlow(listOf(0xff0000, 0x0000ff), 4f))

    /** How red each colour is that was sent, 0 to 255. */
    private fun FakeLink.reds() = sent.mapNotNull { commands ->
        commands.firstOrNull { it.startsWith("7e 00 05 03") }?.split(' ')?.get(4)?.toInt(16)
    }

    @Test
    fun should_go_smoothly_through_a_flow() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(flowing)
            advanceTimeBy(20.seconds)
            assertEquals(red.commands(), link.sent.first())
            assertEquals(true, link.sent.drop(1).all { it.size == 1 }, "only colours")
            val reds = link.reds()
            assertEquals(listOf(0, 255), listOf(reds.min(), reds.max()))
            assertEquals(true, reds.zipWithNext().all { (a, b) -> abs(a - b) <= 5 }, "$reds")
            assertEquals(5, reds.zipWithNext().count { (a, b) -> (a > 127) != (b > 127) }, "changes")
            assertEquals(true, link.sent.size in 600..1300, "${link.sent.size} colours")
            assertEquals(true, link.isHurrying)
            assertEquals(flowing, strip.state.value)
        }
    }

    @Test
    fun should_catch_up_without_a_jump_after_a_stall() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(flowing)
            advanceTimeBy(5.seconds)
            link.stall = 400.milliseconds
            advanceTimeBy(6990.milliseconds)
            val reds = link.reds()
            assertEquals(true, reds.zipWithNext().all { (a, b) -> abs(a - b) <= 5 }, "$reds")
            assertEquals(0, reds.last(), "in time again")
        }
    }

    @Test
    fun should_keep_flowing_with_another_brightness_and_after_off() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(flowing)
            advanceTimeBy(5.seconds)
            val choices = strip.colorChoices
            strip.set(flowing.copy(brightness = 0.5f))
            advanceTimeBy(5.seconds)
            strip.set(flowing.copy(on = false))
            advanceTimeBy(1.seconds)
            assertEquals(red.copy(on = false).commands(), link.sent.last())
            assertEquals(false, link.isHurrying)
            link.sent.clear()
            advanceTimeBy(10.seconds)
            assertEquals(emptyList(), link.sent)
            strip.set(flowing)
            advanceTimeBy(9.seconds)
            assertEquals(3, link.sent.first().size)
            assertEquals(listOf(0, 255), listOf(link.reds().min(), link.reds().max()))
            assertEquals(choices, strip.colorChoices)
        }
    }

    @Test
    fun should_stop_flowing_for_another_color() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(flowing)
            advanceTimeBy(5.seconds)
            val choices = strip.colorChoices
            strip.set(red) // Where the flow began, but someone chose it
            advanceTimeBy(1.seconds)
            assertEquals(choices + 1, strip.colorChoices)
            assertEquals(listOf(red.commands()[1]), link.sent.last())
            link.sent.clear()
            advanceTimeBy(1.minutes)
            assertEquals(emptyList(), link.sent)
        }
    }

    @Test
    fun should_follow_colors_during_a_flow_and_go_back() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(flowing)
            advanceTimeBy(5.seconds)
            link.sent.clear()
            repeat(20) {
                strip.follow(color(1f))
                advanceTimeBy(100.milliseconds)
            }
            assertEquals(setOf(listOf(blue.commands()[1])), link.sent.drop(1).toSet())
            link.sent.clear()
            advanceTimeBy(FOLLOW_TIMEOUT + 9.seconds)
            assertEquals(listOf(0, 255), listOf(link.reds().min(), link.reds().max()))
            assertEquals(true, link.isHurrying)
        }
    }

    @Test
    fun should_wait_longer_for_a_flow_without_power() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(flowing)
            advanceTimeBy(5.seconds)
            link.failures = 1000
            advanceTimeBy(10.minutes)
            assertEquals(true, 1000 - link.failures in 5..20, "${1000 - link.failures} attempts")
            assertEquals(flowing, strip.state.value)
            link.failures = 0
            link.sent.clear()
            advanceTimeBy(FLOW_RETRY_DELAY + 9.seconds)
            assertEquals(3, link.sent.first().size)
            assertEquals(true, link.sent.size > 50, "goes on")
        }
    }

    @Test
    fun should_disconnect_when_idle() = FakeLink().let { link ->
        testStrip(link) { strip ->
            strip.set(red)
            advanceTimeBy(IDLE_DISCONNECT_DELAY - 1.seconds)
            assertEquals(true, link.isConnected)
            strip.set(blue)
            advanceTimeBy(IDLE_DISCONNECT_DELAY - 1.seconds)
            assertEquals(true, link.isConnected)
            advanceTimeBy(2.seconds)
            assertEquals(false, link.isConnected)
        }
    }
}
