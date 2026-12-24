package com.example.ava.tv

import org.junit.Test
import kotlin.test.assertEquals

class SamsungKeyTest {
    /** Reads a pattern the way a TV does, first received bit first. */
    private fun decode(pattern: IntArray): Long {
        assertEquals(68, pattern.size)
        assertEquals(listOf(4480, 4480), pattern.take(2))
        assertEquals(560, pattern[66])
        val bits = pattern.toList().subList(2, 66).chunked(2)
        return bits.fold(0L) { value, (light, dark) ->
            assertEquals(560, light)
            value shl 1 or if (dark > 1000) 1L else 0L
        }
    }

    @Test
    fun should_send_the_known_samsung_codes() {
        val expected = mapOf(
            SamsungKey.POWER to 0xE0E040BF,
            SamsungKey.POWER_ON to 0xE0E09966,
            SamsungKey.POWER_OFF to 0xE0E019E6,
            SamsungKey.VOLUME_UP to 0xE0E0E01F,
            SamsungKey.VOLUME_DOWN to 0xE0E0D02F,
            SamsungKey.MUTE to 0xE0E0F00F,
            SamsungKey.SOURCE to 0xE0E0807F,
            SamsungKey.CHANNEL_UP to 0xE0E048B7,
            SamsungKey.CHANNEL_DOWN to 0xE0E008F7
        )
        assertEquals(expected, SamsungKey.entries.associateWith { decode(it.toPattern()) })
    }

    @Test
    fun should_leave_a_gap_after_each_press() {
        assertEquals(46_000, SamsungKey.VOLUME_UP.toPattern().last())
    }
}
