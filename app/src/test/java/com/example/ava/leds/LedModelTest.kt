package com.example.ava.leds

import org.junit.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        assertEquals(model.namePrefix, LedModel.forName(model.namePrefix)?.namePrefix)
        assertEquals(model, LedModel.forId(model.id))
        val (on, color, brightness) = model.commands(LedState(on = true))
        listOf(on, color, brightness, model.commands(LedState()).single()).forEach {
            assertEquals(9, it.size, model.id)
        }
    }

    @Test
    fun should_try_likely_alternatives_first() {
        val model = LedModel.forName("ELK-BLEDOM")!!
        val alternatives = model.alternatives()
        assertEquals("ELK-BLEDOM/2", alternatives.first().id)
        assertEquals("ELK-BLEDOM", alternatives.first().alternatives().first().id)
        val (same, other) = alternatives.partition { it.characteristicUuid == model.characteristicUuid }
        assertEquals(same + other, alternatives)
    }

    @Test
    fun should_not_repeat_commands_in_alternatives() = LED_MODELS.forEach { model ->
        fun LedModel.everything() = listOf(characteristicUuid) +
                (handshake(LocalDateTime.MIN) + commands(LedState(on = true)) + commands(LedState()))
                    .map { it.hex() }

        val all = (listOf(model) + model.alternatives()).map { it.everything() }
        assertEquals(all.distinct(), all, model.id)
        assertEquals(LED_MODELS.map { it.everything() }.toSet(), all.toSet(), model.id)
        assertFalse(model in model.alternatives())
    }

    @Test
    fun should_send_time_in_handshake() = assertEquals(
        // 2026-12-24 is a Thursday
        listOf("7e 06 83 11 1e 05 04 00 ef", "7e 07 37 ff ff ff 00 ff ef"),
        LedModel.forName("MELK-OF21")!!.handshake(LocalDateTime.of(2026, 12, 24, 17, 30, 5))
            .map { it.hex() }
    )
}
