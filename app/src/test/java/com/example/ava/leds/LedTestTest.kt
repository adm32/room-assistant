package com.example.ava.leds

import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LedTestTest {
    private val model = LedModel.forName("ELK-BLEDOM")!!
    private val sent = mutableListOf<Pair<LedModel, List<String>>>()
    private var openLinks = 0
    private var failures = 0

    /** Links to a strip that only has the characteristic of [model]. */
    private fun createLink(linkModel: LedModel) = object : LedLink {
        init {
            openLinks++
        }

        override val isConnected = true

        override suspend fun send(commands: List<ByteArray>, pause: Duration) {
            if (linkModel.characteristicUuid != model.characteristicUuid)
                throw UnsupportedModelException(linkModel)
            if (failures > 0) {
                failures--
                throw IOException("Test failure")
            }
            sent += linkModel to commands.map { it.hex() }
        }

        override fun close() {
            openLinks--
        }
    }

    private fun LedModel.testCommands() =
        TEST_STATES.map { state -> this to commands(state).map { it.hex() } }

    @Test
    fun should_show_colors() = runTest {
        assertTrue(LedTest(model, ::createLink).showColors())
        assertEquals(model.testCommands(), sent)
        assertEquals(0, openLinks)
    }

    @Test
    fun should_try_all_commands_the_strip_can_receive() = runTest {
        val test = LedTest(model, ::createLink)
        val tried = mutableListOf<LedModel>()
        do {
            if (!test.showColors()) break
            tried += test.model
        } while (test.next())
        val expected = (listOf(model) + model.alternatives())
            .filter { it.characteristicUuid == model.characteristicUuid }
        assertEquals(expected, tried)
        assertEquals(expected.flatMap { it.testCommands() }, sent)
        assertEquals(test.count, test.number)
        assertFalse(test.next())
        assertEquals(0, openLinks)
    }

    @Test
    fun should_retry_once() = runTest {
        failures = 1
        assertTrue(LedTest(model, ::createLink).showColors())
        assertEquals(model.testCommands(), sent)
        failures = 2
        assertFailsWith<IOException> { LedTest(model, ::createLink).showColors() }
        assertEquals(0, openLinks)
    }
}
