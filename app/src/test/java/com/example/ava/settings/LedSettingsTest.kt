package com.example.ava.settings

import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class LedSettingsTest {
    private val two = LedSettings().plus("ELK-BLEDOM", "A").plus("ELK-BLEDOM", "B")

    @Test
    fun should_number_strips() {
        assertEquals(listOf(1 to "A", 2 to "B"), two.strips.map { it.number to it.address })
    }

    @Test
    fun should_not_add_strip_twice() {
        assertEquals(two, two.plus("ELK-BLEDOM", "A"))
    }

    @Test
    fun should_keep_numbers_and_reuse_free_ones() {
        val one = two.minus("A")
        assertEquals(listOf(2 to "B"), one.strips.map { it.number to it.address })
        assertEquals(
            listOf(1 to "C", 2 to "B"),
            one.plus("MELK", "C").strips.map { it.number to it.address }
        )
    }

    @Test
    fun should_read_settings_of_first_version() = runTest {
        // It stored a single strip, which has to be added again
        val old = """{"deviceName":"ELK-BLEDOM","address":"A"}""".byteInputStream()
        val serializer = SettingsSerializer(LedSettings.serializer(), LedSettings())
        assertEquals(LedSettings(), serializer.readFrom(old))
    }
}
