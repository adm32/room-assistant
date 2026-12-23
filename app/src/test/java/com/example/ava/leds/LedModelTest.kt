package com.example.ava.leds

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal fun ByteArray.hex() = joinToString(" ") { "%02x".format(it) }

class LedModelTest {
    private fun commands(name: String, state: LedState) =
        LedModel.forName(name)!!.commands(state).map { it.hex() }

    @Test
    fun should_find_most_specific_model() {
        assertEquals("ELK-BLEDOM", LedModel.forName("ELK-BLEDOM   ")?.namePrefix)
        assertEquals("ELK-BLEDOB", LedModel.forName("elk-bledob01")?.namePrefix)
        assertEquals("ELK-BLE", LedModel.forName("ELK-BLEXYZ")?.namePrefix)
        assertEquals("MELK-OA10", LedModel.forName("MELK-OA10 5A")?.namePrefix)
        assertEquals("MELK", LedModel.forName("MELK-12")?.namePrefix)
    }

    @Test
    fun should_not_find_unsupported_devices() {
        assertNull(LedModel.forName(""))
        assertNull(LedModel.forName("JBL Flip 5"))
    }

    @Test
    fun should_create_commands_when_on() = assertEquals(
        listOf(
            "7e 00 04 f0 00 01 ff 00 ef",
            "7e 00 05 03 ff 80 00 00 ef",
            "7e 00 01 32 ff 00 ff 00 ef"
        ),
        commands(
            "ELK-BLEDOM",
            LedState(on = true, brightness = 0.5f, red = 1f, green = 0.5f, blue = 0f)
        )
    )

    @Test
    fun should_only_turn_off_when_off() =
        assertEquals(listOf("7e 00 04 00 00 00 ff 00 ef"), commands("ELK-BLEDOM", LedState()))

    @Test
    fun should_keep_values_in_range() = assertEquals(
        listOf("7e 00 05 03 ff 00 ff 00 ef", "7e 00 01 01 ff 00 ff 00 ef"),
        commands("ELK-BLEDOM", LedState(on = true, brightness = 0f, red = 2f, green = -1f)).drop(1)
    )

    @Test
    fun all_models_should_have_valid_commands() = LED_MODELS.forEach { model ->
        assertEquals(model, LedModel.forName(model.namePrefix))
        val (on, color, brightness) = model.commands(LedState(on = true))
        listOf(on, color, brightness, model.commands(LedState()).single()).forEach {
            assertEquals(9, it.size, model.namePrefix)
        }
    }
}
