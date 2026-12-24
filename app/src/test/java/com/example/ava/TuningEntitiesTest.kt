package com.example.ava

import com.example.ava.esphome.entities.SelectEntity
import com.example.ava.esphome.entities.SensorEntity
import com.example.ava.esphome.entities.UpdateEntity
import com.example.ava.esphome.entities.UpdateEntityState
import com.example.esphomeproto.api.ListEntitiesSelectResponse
import com.example.esphomeproto.api.SelectStateResponse
import com.example.esphomeproto.api.SensorStateResponse
import com.example.esphomeproto.api.UpdateCommand
import com.example.esphomeproto.api.UpdateStateResponse
import com.example.esphomeproto.api.listEntitiesRequest
import com.example.esphomeproto.api.selectCommandRequest
import com.example.esphomeproto.api.updateCommandRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class TuningEntitiesTest {
    @Test
    fun should_select_an_option() = runTest {
        val state = MutableStateFlow(1)
        val entity = SelectEntity(
            key = 5, name = "Mode", objectId = "mode", icon = "", options = mapOf(1 to "One", 2 to "Two"),
            getState = state, setState = { state.value = it }
        )
        val listed = entity.handleMessage(listEntitiesRequest { }).first() as ListEntitiesSelectResponse
        assertEquals(listOf("One", "Two"), listed.optionsList)
        assertEquals("One", (entity.subscribe().first() as SelectStateResponse).state)

        for ((key, option) in listOf(5 to "Two", 6 to "One", 5 to "Unknown"))
            entity.handleMessage(selectCommandRequest { this.key = key; this.state = option }).toList()
        assertEquals("Two", (entity.subscribe().first() as SelectStateResponse).state)

        state.value = 3 // Chosen in a newer version
        assertEquals(true, (entity.subscribe().first() as SelectStateResponse).missingState)
    }

    @Test
    fun should_show_a_measurement() = runTest {
        val entity = SensorEntity(
            key = 1, name = "Score", objectId = "score", icon = "", unit = "%", getState = flowOf(62f)
        )
        assertEquals(62f, (entity.subscribe().first() as SensorStateResponse).state)
    }

    @Test
    fun should_check_for_and_install_updates() = runTest {
        val actions = mutableListOf<String>()
        val entity = UpdateEntity(
            key = 1, name = "App", objectId = "app", releaseUrl = "",
            getState = flowOf(UpdateEntityState("1.0.0", "1.1.0", isInstalling = false)),
            onCheck = { actions += "check" }, onInstall = { actions += "install" }
        )
        val state = entity.subscribe().first() as UpdateStateResponse
        assertEquals("1.0.0" to "1.1.0", state.currentVersion to state.latestVersion)
        for (command in listOf(UpdateCommand.UPDATE_COMMAND_CHECK, UpdateCommand.UPDATE_COMMAND_UPDATE))
            entity.handleMessage(updateCommandRequest { key = 1; this.command = command }).toList()
        assertEquals(listOf("check", "install"), actions)
    }
}
