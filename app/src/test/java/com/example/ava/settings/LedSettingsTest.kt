package com.example.ava.settings

import com.example.ava.leds.LedFlow
import com.example.ava.leds.LedModel
import com.example.ava.leds.LedState
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.ByteArrayOutputStream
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
    fun should_remember_model_of_one_strip() {
        val model = LedModel.forId("ELK-BLEDOM/2")!!
        assertEquals(
            listOf("ELK-BLEDOM", "ELK-BLEDOM/2"),
            two.withModel("B", model).strips.map { it.model?.id }
        )
    }

    @Test
    fun should_save_and_read_state_of_one_strip() = runTest {
        val orange = LedState(on = true, brightness = 0.5f, green = 0.35f, blue = 0f)
            .withFlow(LedFlow(listOf(0xff5900, 0xff0080), 7.5f))
        val serializer = SettingsSerializer(LedSettings.serializer(), LedSettings())
        val file = ByteArrayOutputStream()
        serializer.writeTo(two.withState("B", orange), file)
        val settings = serializer.readFrom(file.toByteArray().inputStream())
        assertEquals(listOf(LedState(), orange), settings.strips.map { it.lastState })
    }

    @Test
    fun should_read_strips_without_model() = runTest {
        val old = """{"strips":[{"number":1,"deviceName":"ELK-BLEDOM","address":"A"}]}"""
        val serializer = SettingsSerializer(LedSettings.serializer(), LedSettings())
        val settings = serializer.readFrom(old.byteInputStream())
        assertEquals("ELK-BLEDOM", settings.strips.single().model?.id)
        assertEquals(LedState(), settings.strips.single().lastState)
    }

    @Test
    fun should_read_settings_of_first_version() = runTest {
        // It stored a single strip, which has to be added again
        val old = """{"deviceName":"ELK-BLEDOM","address":"A"}""".byteInputStream()
        val serializer = SettingsSerializer(LedSettings.serializer(), LedSettings())
        assertEquals(LedSettings(), serializer.readFrom(old))
    }
}
