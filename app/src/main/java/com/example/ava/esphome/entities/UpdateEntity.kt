package com.example.ava.esphome.entities

import com.example.esphomeproto.api.EntityCategory
import com.example.esphomeproto.api.ListEntitiesRequest
import com.example.esphomeproto.api.UpdateCommand
import com.example.esphomeproto.api.UpdateCommandRequest
import com.example.esphomeproto.api.listEntitiesUpdateResponse
import com.example.esphomeproto.api.updateStateResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

data class UpdateEntityState(val currentVersion: String, val latestVersion: String, val isInstalling: Boolean)

/** Shows whether there is a new version of the app, and installs it. */
class UpdateEntity(
    val key: Int,
    val name: String,
    val objectId: String,
    val releaseUrl: String,
    val getState: Flow<UpdateEntityState>,
    val onCheck: suspend () -> Unit,
    val onInstall: suspend () -> Unit
) : Entity {
    override fun handleMessage(message: MessageLite) = flow {
        when (message) {
            is ListEntitiesRequest -> emit(listEntitiesUpdateResponse {
                key = this@UpdateEntity.key
                name = this@UpdateEntity.name
                objectId = this@UpdateEntity.objectId
                entityCategory = EntityCategory.ENTITY_CATEGORY_CONFIG
            })

            is UpdateCommandRequest -> {
                if (message.key == key) when (message.command) {
                    UpdateCommand.UPDATE_COMMAND_UPDATE -> onInstall()
                    UpdateCommand.UPDATE_COMMAND_CHECK -> onCheck()
                    else -> {}
                }
            }
        }
    }

    override fun subscribe() = getState.map {
        updateStateResponse {
            key = this@UpdateEntity.key
            currentVersion = it.currentVersion
            latestVersion = it.latestVersion
            inProgress = it.isInstalling
            title = "Room Assistant"
            releaseUrl = this@UpdateEntity.releaseUrl
        }
    }
}
