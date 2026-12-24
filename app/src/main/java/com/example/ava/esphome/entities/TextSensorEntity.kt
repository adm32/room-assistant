package com.example.ava.esphome.entities

import com.example.esphomeproto.api.EntityCategory
import com.example.esphomeproto.api.ListEntitiesRequest
import com.example.esphomeproto.api.listEntitiesTextSensorResponse
import com.example.esphomeproto.api.textSensorStateResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** Home Assistant doesn't accept longer states. */
const val MAX_TEXT_LENGTH = 255

/** A text about the app itself. */
class TextSensorEntity(
    val key: Int,
    val name: String,
    val objectId: String,
    val icon: String,
    val getState: Flow<String>
) : Entity {
    override fun handleMessage(message: MessageLite) = flow {
        if (message is ListEntitiesRequest) emit(listEntitiesTextSensorResponse {
            key = this@TextSensorEntity.key
            name = this@TextSensorEntity.name
            objectId = this@TextSensorEntity.objectId
            icon = this@TextSensorEntity.icon
            entityCategory = EntityCategory.ENTITY_CATEGORY_DIAGNOSTIC
        })
    }

    override fun subscribe() = getState.map {
        textSensorStateResponse {
            key = this@TextSensorEntity.key
            state = it.take(MAX_TEXT_LENGTH)
        }
    }
}
