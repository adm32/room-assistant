package com.example.ava.hub

import com.example.ava.leds.LedState
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StripGlowTest {
    private fun raw(color: Int) = LedState(on = true).withColor(color)

    private fun assertClose(expected: Int, actual: Int?) {
        assertNotNull(actual)
        val far = listOf(16, 8, 0).maxOf { abs((expected shr it and 0xff) - (actual shr it and 0xff)) }
        assertTrue(far <= 6, "%06X instead of %06X".format(actual, expected))
    }

    @Test
    fun should_show_the_colour_that_an_eye_sees() {
        assertClose(0xFF6A00, raw(0xFF1A00).asSeen())
        assertClose(0xFFFFFF, raw(0xFFB380).asSeen())
        assertClose(0xFFFFFF, raw(0xFF644C).asSeen(white = 0xFF644C))
        assertClose(0x0000FF, raw(0x0000FF).asSeen())
    }

    @Test
    fun should_be_as_bright_as_it_can_be() {
        assertEquals(raw(0xFF0000).asSeen(), raw(0x200000).asSeen())
        assertEquals(0xFF0000, raw(0xFF0000).copy(brightness = 0.1f).asSeen())
    }

    @Test
    fun should_have_no_colour_in_the_dark() = assertNull(raw(0x000000).asSeen())
}
