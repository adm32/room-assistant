package com.example.ava.hub

import com.example.esphomeproto.api.HomeassistantActionRequest
import com.example.esphomeproto.api.SubscribeHomeAssistantStateResponse
import com.example.esphomeproto.api.homeAssistantStateResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeStatesTest {
    private val state = HubState(
        things = listOf(
            HubThing("light.strip", "Strip", "strip", color = 0xFFFFFF, brightness = 100),
            HubThing("switch.plug", "Plug", isOn = true)
        ),
        batteries = listOf(HubBattery("sensor.phone_battery_level", "Phone", level = 10)),
        weather = "weather.home"
    )

    @Test
    fun should_ask_for_each_state_once() = runTest {
        val wanted = MutableStateFlow(state.homeKeys())
        val home = HomeStates(wanted)
        val sent = mutableListOf<MessageLite>()
        val job = home.subscribe().onEach { sent += it }.launchIn(this)
        runCurrent()
        wanted.value += HomeKey("switch.new")
        runCurrent()
        assertEquals(
            listOf(
                "light.strip", "light.strip/rgb_color", "light.strip/brightness", "switch.plug",
                "sensor.phone_battery_level", "sensor.phone_battery_state", "weather.home/temperature", "switch.new"
            ),
            sent.map { it as SubscribeHomeAssistantStateResponse }
                .map { if (it.attribute.isEmpty()) it.entityId else "${it.entityId}/${it.attribute}" }
        )
        job.cancel()
    }

    @Test
    fun should_send_events_only_while_connected() = runTest {
        val home = HomeStates(MutableStateFlow(emptySet()))
        assertFalse(home.send(mapOf("action" to "turn_on")))
        val sent = mutableListOf<MessageLite>()
        val job = home.subscribe().onEach { sent += it }.launchIn(this)
        runCurrent()
        assertTrue(home.send(mapOf("action" to "turn_on", "entity_id" to "light.strip")))
        runCurrent()
        val event = sent.single() as HomeassistantActionRequest
        assertEquals("esphome.room_assistant_hub", event.service)
        assertTrue(event.isEvent)
        assertEquals("light.strip", event.dataList.single { it.key == "entity_id" }.value)
        job.cancel()
    }

    @Test
    fun should_show_what_home_assistant_says() = runTest {
        val home = HomeStates(MutableStateFlow(emptySet()))
        suspend fun say(id: String, text: String, name: String = "") = home.handleMessage(homeAssistantStateResponse {
            entityId = id
            state = text
            attribute = name
        }).collect()
        say("light.strip", "on")
        say("light.strip", "(255, 82, 18)", "rgb_color")
        say("light.strip", "204", "brightness")
        say("switch.plug", "unavailable")
        say("sensor.phone_battery_level", "61")
        say("sensor.phone_battery_state", "Charging")
        say("weather.home", "3.4", "temperature")
        val shown = state.withHome(home.values.value)
        assertEquals(HubThing("light.strip", "Strip", "strip", true, false, 0xFF5212, 80), shown.things[0])
        assertTrue(shown.things[1].isGone)
        assertEquals(61, shown.batteries[0].level)
        assertTrue(shown.batteries[0].isCharging)
        assertEquals("3°", home.values.value.temperature("weather.home"))

        // a light that is off has no colour, the last one is still right
        say("light.strip", "off")
        say("light.strip", "None", "rgb_color")
        val off = state.withHome(home.values.value).things[0]
        assertFalse(off.isOn)
        assertEquals(0xFFFFFF, off.color)
    }

    @Test
    fun should_show_a_tapped_lamp_before_it_answers() {
        val tapped = state.things[1].copy(isOn = false)
        assertFalse(state.withPressed(mapOf(tapped.id to tapped)).things[1].isOn)
    }

    @Test
    fun should_not_show_old_numbers_when_the_computer_is_off() {
        val old = HubState(
            gauges = mapOf("pc" to HubGauges("PC", "", listOf(HubGauge("chip", 0.5f, "50%")))),
            media = HubMedia("Song"), isBusy = true
        ).withoutPc()
        assertEquals("–", old.gauges.getValue("pc").rings.single().text)
        assertEquals(null, old.media)
        assertFalse(old.isBusy)
    }
}
