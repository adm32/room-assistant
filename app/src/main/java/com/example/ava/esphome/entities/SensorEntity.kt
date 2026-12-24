package com.example.ava.esphome.entities

import com.example.esphomeproto.api.EntityCategory
import com.example.esphomeproto.api.ListEntitiesRequest
import com.example.esphomeproto.api.SensorStateClass
import com.example.esphomeproto.api.listEntitiesSensorResponse
import com.example.esphomeproto.api.sensorStateResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** A measurement about the app itself. */
class SensorEntity(
    val key: Int,
    val name: String,
    val objectId: String,
    val icon: String,
    val unit: String,
    val getState: Flow<Float>
) : Entity {
    override fun handleMessage(message: MessageLite) = flow {
        if (message is ListEntitiesRequest) emit(listEntitiesSensorResponse {
            key = this@SensorEntity.key
            name = this@SensorEntity.name
            objectId = this@SensorEntity.objectId
            icon = this@SensorEntity.icon
            unitOfMeasurement = unit
            forceUpdate = true // The same value again is a new measurement
            stateClass = SensorStateClass.STATE_CLASS_MEASUREMENT
            entityCategory = EntityCategory.ENTITY_CATEGORY_DIAGNOSTIC
        })
    }

    override fun subscribe() = getState.map {
        sensorStateResponse {
            key = this@SensorEntity.key
            state = it
        }
    }
}
