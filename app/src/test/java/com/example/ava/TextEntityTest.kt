package com.example.ava

import com.example.ava.esphome.entities.TextEntity
import com.example.esphomeproto.api.ListEntitiesTextResponse
import com.example.esphomeproto.api.TextStateResponse
import com.example.esphomeproto.api.listEntitiesRequest
import com.example.esphomeproto.api.textCommandRequest
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class TextEntityTest {
    private val state = MutableStateFlow("")
    private val entity = TextEntity(
        key = 1001,
        name = "LED Strip Changing Colors",
        objectId = "led_strip_changing_colors",
        icon = "mdi:gradient-horizontal",
        pattern = "^[a-z]*$",
        getState = state,
        setState = { state.value = it }
    )

    private suspend fun send(message: MessageLite) = entity.handleMessage(message).toList()

    @Test
    fun should_list_a_text() = runTest {
        val response = send(listEntitiesRequest { }).single() as ListEntitiesTextResponse
        assertEquals(1001, response.key)
        assertEquals("led_strip_changing_colors", response.objectId)
        assertEquals("^[a-z]*$", response.pattern)
        assertEquals(255, response.maxLength)
    }

    @Test
    fun should_change_only_its_own_text() = runTest {
        send(textCommandRequest { key = 1001; this.state = "abc" })
        send(textCommandRequest { key = 1002; this.state = "def" })
        assertEquals("abc", (entity.subscribe().first() as TextStateResponse).state)
    }
}
