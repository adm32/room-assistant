package com.example.ava.leds

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class LedStripTest {
    private class FakeLink(
        var failures: Int = 0,
        val error: Exception = IOException("Test failure")
    ) : LedLink {
        val sent = mutableListOf<List<String>>()
        var isConnected = false

        override suspend fun send(commands: List<ByteArray>) {
            isConnected = true
            if (failures > 0) {
                failures--
                throw error
            }
            sent += commands.map { it.hex() }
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
        LedStrip(coroutineContext, model, link).use { block(it) }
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
