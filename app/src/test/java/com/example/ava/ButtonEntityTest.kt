package com.example.ava

import com.example.ava.esphome.entities.ButtonEntity
import com.example.esphomeproto.api.ListEntitiesButtonResponse
import com.example.esphomeproto.api.buttonCommandRequest
import com.example.esphomeproto.api.listEntitiesRequest
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class ButtonEntityTest {
    private var presses = 0
    private val entity = ButtonEntity(
        key = 100,
        name = "TV Mute",
        objectId = "tv_mute",
        icon = "mdi:volume-mute",
        onPress = { presses++ }
    )

    @Test
    fun should_list_a_button() = runTest {
        val response = entity.handleMessage(listEntitiesRequest { }).toList().single()
                as ListEntitiesButtonResponse
        assertEquals(100, response.key)
        assertEquals("TV Mute", response.name)
        assertEquals("tv_mute", response.objectId)
        assertEquals("mdi:volume-mute", response.icon)
        assertEquals(0, presses)
    }

    @Test
    fun should_only_react_to_its_own_key() = runTest {
        entity.handleMessage(buttonCommandRequest { key = 101 }).toList()
        assertEquals(0, presses)
        entity.handleMessage(buttonCommandRequest { key = 100 }).toList()
        assertEquals(1, presses)
    }
}
