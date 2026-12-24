package com.example.ava.esphome.entities

import com.example.esphomeproto.api.EntityCategory
import com.example.esphomeproto.api.ListEntitiesRequest
import com.example.esphomeproto.api.SelectCommandRequest
import com.example.esphomeproto.api.listEntitiesSelectResponse
import com.example.esphomeproto.api.selectStateResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** A setting with a few [options], which have the names that Home Assistant shows. */
class SelectEntity<T>(
    val key: Int,
    val name: String,
    val objectId: String,
    val icon: String,
    val options: Map<T, String>,
    val getState: Flow<T>,
    val setState: suspend (T) -> Unit
) : Entity {
    override fun handleMessage(message: MessageLite) = flow {
        when (message) {
            is ListEntitiesRequest -> emit(listEntitiesSelectResponse {
                key = this@SelectEntity.key
                name = this@SelectEntity.name
                objectId = this@SelectEntity.objectId
                icon = this@SelectEntity.icon
                options += this@SelectEntity.options.values
                entityCategory = EntityCategory.ENTITY_CATEGORY_CONFIG
            })

            is SelectCommandRequest -> {
                if (message.key == key)
                    options.entries.firstOrNull { it.value == message.state }?.let { setState(it.key) }
            }
        }
    }

    override fun subscribe() = getState.map {
        selectStateResponse {
            key = this@SelectEntity.key
            state = options[it] ?: ""
            missingState = it !in options
        }
    }
}
