package com.example.ava.esphome.entities

import com.example.esphomeproto.api.EntityCategory
import com.example.esphomeproto.api.ListEntitiesRequest
import com.example.esphomeproto.api.TextCommandRequest
import com.example.esphomeproto.api.listEntitiesTextResponse
import com.example.esphomeproto.api.textStateResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** A text that Home Assistant can change. It and every state have to match the [pattern]. */
class TextEntity(
    val key: Int,
    val name: String,
    val objectId: String,
    val icon: String,
    val pattern: String,
    val getState: Flow<String>,
    val setState: (String) -> Unit
) : Entity {
    override fun handleMessage(message: MessageLite) = flow {
        when (message) {
            is ListEntitiesRequest -> emit(listEntitiesTextResponse {
                key = this@TextEntity.key
                name = this@TextEntity.name
                objectId = this@TextEntity.objectId
                icon = this@TextEntity.icon
                pattern = this@TextEntity.pattern
                maxLength = MAX_TEXT_LENGTH
                entityCategory = EntityCategory.ENTITY_CATEGORY_CONFIG
            })

            is TextCommandRequest -> {
                if (message.key == key) setState(message.state)
            }
        }
    }

    override fun subscribe() = getState.map {
        textStateResponse {
            key = this@TextEntity.key
            state = it
        }
    }
}
