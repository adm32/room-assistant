package com.example.ava.leds

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class LedFlowTest {
    private val flow = LedFlow(listOf(0xff0000, 0x0000ff, 0x00ff00), 4f)

    @Test
    fun should_go_through_all_colors_and_start_again() {
        val colors = listOf(0, 4, 8, 12, 16).map { flow.at(it.seconds) }
        assertEquals(listOf(0xff0000, 0x0000ff, 0x00ff00, 0xff0000, 0x0000ff), colors)
    }

    @Test
    fun should_mix_colors_on_the_way() {
        assertEquals(0x80007f, flow.at(2.seconds))
        // Slower near the colour itself
        assertEquals(0xda0025, flow.at(1.seconds))
    }

    @Test
    fun should_read_what_it_writes() {
        assertEquals("FF0000 0000FF 00FF00 4s", flow.toString())
        listOf(flow, flow.copy(seconds = 0.5f), LedFlow(List(12) { it * 0x010203 }, 599.25f)).forEach {
            assertEquals(it, LedFlow.parse(it.toString()))
            assertEquals(true, Regex(LedFlow.PATTERN).matches(it.toString()))
        }
    }

    @Test
    fun should_not_read_anything_else() {
        listOf(
            "", " ", "red blue 4s", "FF0000 4s", "FF0000 0000FF", "FF0000 0000FF 4", "FF0000 0000FF -4s",
            "#FF0000 #0000FF 4s", "FF0000  0000FF 4s", "FF0000 0000FF 4s ", "FF0000 ".repeat(13) + "4s"
        ).forEach { assertNull(LedFlow.parse(it), it) }
    }

    @Test
    fun should_not_get_too_fast() {
        assertEquals(0.5f, LedFlow.parse("FF0000 0000FF 0s")?.seconds)
    }
}
