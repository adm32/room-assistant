package com.example.ava.esphome.entities

import com.example.ava.leds.LedState
import com.example.esphomeproto.api.ColorMode
import com.example.esphomeproto.api.LightCommandRequest
import com.example.esphomeproto.api.ListEntitiesRequest
import com.example.esphomeproto.api.lightStateResponse
import com.example.esphomeproto.api.listEntitiesLightResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** An RGB light. Closing it calls [onClose]. */
class LightEntity(
    val key: Int,
    val name: String,
    val objectId: String,
    val state: StateFlow<LedState>,
    val setState: (LedState) -> Unit,
    val onClose: () -> Unit
) : Entity, AutoCloseable {
    override fun handleMessage(message: MessageLite) = flow {
        when (message) {
            is ListEntitiesRequest -> emit(listEntitiesLightResponse {
                key = this@LightEntity.key
                name = this@LightEntity.name
                objectId = this@LightEntity.objectId
                supportedColorModes += ColorMode.COLOR_MODE_RGB
            })

            is LightCommandRequest -> {
                if (message.key == key)
                    setState(state.value.updatedBy(message))
            }
        }
    }

    override fun subscribe() = state.map {
        val (level, color) = it.splitColor()
        lightStateResponse {
            key = this@LightEntity.key
            state = it.on
            brightness = it.brightness
            colorMode = ColorMode.COLOR_MODE_RGB
            colorBrightness = level
            red = color[0]
            green = color[1]
            blue = color[2]
        }
    }

    override fun close() = onClose()
}

/**
 * Applies the parts of the state that are set in the command. ESPHome sends the colour scaled so
 * that its strongest channel is 1, with the actual strength in color_brightness. Choosing a colour
 * ends a flow.
 */
internal fun LedState.updatedBy(command: LightCommandRequest): LedState {
    val (currentLevel, currentColor) = splitColor()
    val color = if (command.hasRgb) listOf(command.red, command.green, command.blue) else currentColor
    val level = if (command.hasColorBrightness) command.colorBrightness else currentLevel
    return LedState(
        on = if (command.hasState) command.state else on,
        brightness = if (command.hasBrightness) command.brightness else brightness,
        red = color[0] * level,
        green = color[1] * level,
        blue = color[2] * level,
        flow = flow.takeIf { !command.hasRgb }
    )
}

/** Splits the colour into the strength of its strongest channel and the colour scaled to 1. */
private fun LedState.splitColor(): Pair<Float, List<Float>> {
    val color = listOf(red, green, blue)
    val level = color.max()
    return level to if (level > 0f) color.map { it / level } else listOf(1f, 1f, 1f)
}
