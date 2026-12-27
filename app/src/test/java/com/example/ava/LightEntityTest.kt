package com.example.ava

import com.example.ava.esphome.entities.LightEntity
import com.example.ava.leds.LedFlow
import com.example.ava.leds.LedState
import com.example.esphomeproto.api.ColorMode
import com.example.esphomeproto.api.LightStateResponse
import com.example.esphomeproto.api.ListEntitiesLightResponse
import com.example.esphomeproto.api.lightCommandRequest
import com.example.esphomeproto.api.listEntitiesRequest
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class LightEntityTest {
    private val state = MutableStateFlow(LedState())
    private val entity = LightEntity(
        key = 4,
        name = "LED Strip",
        objectId = "led_strip",
        state = state,
        setState = { state.value = it },
        onClose = {}
    )

    private suspend fun send(message: MessageLite) = entity.handleMessage(message).toList()

    @Test
    fun should_list_an_rgb_light() = runTest {
        val response = send(listEntitiesRequest { }).single() as ListEntitiesLightResponse
        assertEquals(4, response.key)
        assertEquals("led_strip", response.objectId)
        assertEquals(listOf(ColorMode.COLOR_MODE_RGB), response.supportedColorModesList)
    }

    @Test
    fun should_turn_on_and_keep_color() = runTest {
        state.value = LedState(on = false, brightness = 0.5f, red = 0.25f, green = 0.5f, blue = 0f)
        send(lightCommandRequest { key = 4; hasState = true; this.state = true })
        assertEquals(
            LedState(on = true, brightness = 0.5f, red = 0.25f, green = 0.5f, blue = 0f),
            state.value
        )
    }

    @Test
    fun should_set_color_and_brightness() = runTest {
        send(lightCommandRequest {
            key = 4
            hasState = true
            this.state = true
            hasBrightness = true
            brightness = 0.25f
            hasRgb = true
            red = 1f
            green = 0.5f
            blue = 0f
            hasColorBrightness = true
            colorBrightness = 0.5f
        })
        assertEquals(
            LedState(on = true, brightness = 0.25f, red = 0.5f, green = 0.25f, blue = 0f),
            state.value
        )
    }

    @Test
    fun should_end_flow_only_for_another_color() = runTest {
        val flowing = LedState().withFlow(LedFlow(listOf(0xff0000, 0x0000ff), 4f))
        state.value = flowing
        send(lightCommandRequest { key = 4; hasBrightness = true; brightness = 0.5f })
        send(lightCommandRequest { key = 4; hasState = true; this.state = false })
        assertEquals(flowing.copy(on = false, brightness = 0.5f), state.value)
        send(lightCommandRequest { key = 4; hasRgb = true; red = 1f; green = 0f; blue = 0f })
        assertEquals(null, state.value.flow)
    }

    @Test
    fun should_ignore_commands_for_other_entities() = runTest {
        send(lightCommandRequest { key = 5; hasState = true; this.state = true })
        assertEquals(LedState(), state.value)
    }

    @Test
    fun should_report_state() = runTest {
        state.value = LedState(on = true, brightness = 0.75f, red = 0.5f, green = 0.25f, blue = 0f)
        val response = entity.subscribe().first() as LightStateResponse
        assertEquals(4, response.key)
        assertEquals(true, response.state)
        assertEquals(0.75f, response.brightness)
        assertEquals(ColorMode.COLOR_MODE_RGB, response.colorMode)
        assertEquals(0.5f, response.colorBrightness)
        assertEquals(listOf(1f, 0.5f, 0f), listOf(response.red, response.green, response.blue))
    }

    @Test
    fun should_report_black() = runTest {
        state.value = LedState(on = true, red = 0f, green = 0f, blue = 0f)
        val response = entity.subscribe().first() as LightStateResponse
        assertEquals(0f, response.colorBrightness)
    }
}
