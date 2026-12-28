package com.example.ava.hub

import com.example.ava.esphome.entities.Entity
import com.example.esphomeproto.api.HomeAssistantStateResponse
import com.example.esphomeproto.api.homeassistantActionRequest
import com.example.esphomeproto.api.homeassistantServiceMap
import com.example.esphomeproto.api.subscribeHomeAssistantStateResponse
import com.google.protobuf.MessageLite
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt

/** The event that Home Assistant gets when something is tapped while no computer is connected. */
private const val EVENT = "esphome.room_assistant_hub"

/** The state of something in Home Assistant, or one of its attributes. */
data class HomeKey(val entityId: String, val attribute: String = "")

/**
 * Follows the lamps, batteries and the weather in Home Assistant, so that the home screen is up to
 * date without a computer too. Home Assistant offers that to every ESPHome device.
 */
class HomeStates(private val wanted: Flow<Set<HomeKey>>) : Entity {
    private val _values = MutableStateFlow<Map<HomeKey, String>>(emptyMap())
    val values = _values.asStateFlow()
    private val events = MutableSharedFlow<MessageLite>(0, 16, BufferOverflow.DROP_OLDEST)

    override fun handleMessage(message: MessageLite) = flow<MessageLite> {
        if (message is HomeAssistantStateResponse)
            _values.update { it + (HomeKey(message.entityId, message.attribute) to message.state) }
    }

    override fun subscribe() = merge(subscriptions(), events).onCompletion { _values.value = emptyMap() }

    private fun subscriptions() = flow<MessageLite> {
        val asked = mutableSetOf<HomeKey>()
        wanted.collect { keys ->
            for (key in keys - asked) {
                asked += key
                emit(subscribeHomeAssistantStateResponse {
                    entityId = key.entityId
                    attribute = key.attribute
                })
            }
        }
    }

    /** Asks an automation in Home Assistant to do it. Returns whether Home Assistant is there. */
    fun send(what: Map<String, String>): Boolean {
        if (events.subscriptionCount.value == 0) return false
        return events.tryEmit(homeassistantActionRequest {
            service = EVENT
            isEvent = true
            data += what.map { (name, text) ->
                homeassistantServiceMap {
                    key = name
                    value = text
                }
            }
        })
    }
}

private const val LEVEL = "_battery_level"
private const val CHARGING = "_battery_state"

/** The sensor that tells whether a device is charging, null if there is none. */
private val HubBattery.chargingId get() = if (id.endsWith(LEVEL)) id.removeSuffix(LEVEL) + CHARGING else null

/** What Home Assistant has to tell for this home screen. */
internal fun HubState.homeKeys(): Set<HomeKey> = buildSet {
    for (thing in things) {
        add(HomeKey(thing.id))
        if (thing.color != null) add(HomeKey(thing.id, "rgb_color"))
        if (thing.brightness != null) add(HomeKey(thing.id, "brightness"))
    }
    for (battery in batteries) {
        add(HomeKey(battery.id))
        battery.chargingId?.let { add(HomeKey(it)) }
    }
    if (weather.isNotEmpty()) add(HomeKey(weather, "temperature"))
}.filterTo(mutableSetOf()) { '.' in it.entityId }

/** The home screen with what Home Assistant knows. It counts more, because it is told at once. */
internal fun HubState.withHome(values: Map<HomeKey, String>): HubState {
    if (values.isEmpty()) return this
    fun of(id: String, attribute: String = "") =
        values[HomeKey(id, attribute)]?.takeUnless { it.isEmpty() || it == "None" }
    return copy(
        things = things.map { thing ->
            val state = of(thing.id) ?: return@map thing
            thing.copy(
                isOn = state == "on",
                isGone = state == "unavailable" || state == "unknown",
                color = thing.color?.let { of(thing.id, "rgb_color")?.toRgb() ?: it },
                brightness = thing.brightness?.let {
                    val of255 = of(thing.id, "brightness")?.toFloatOrNull() ?: return@let it
                    (of255 / 2.55f).roundToInt().coerceIn(1, 100)
                }
            )
        },
        batteries = batteries.map { battery ->
            battery.copy(
                level = of(battery.id)?.toFloatOrNull()?.roundToInt()?.coerceIn(0, 100) ?: battery.level,
                isCharging = battery.chargingId?.let { of(it) }?.equals("charging", ignoreCase = true)
                    ?: battery.isCharging
            )
        }
    )
}

/** Python writes colours like (255, 0, 0). */
internal fun String.toRgb(): Int? {
    val parts = trim('(', ')', '[', ']').split(',').map { it.trim().toFloatOrNull()?.roundToInt() ?: return null }
    if (parts.size != 3) return null
    return parts.fold(0) { all, part -> (all shl 8) or part.coerceIn(0, 255) }
}

/** The outdoor temperature, for example "3°", or nothing. */
internal fun Map<HomeKey, String>.temperature(weather: String): String =
    get(HomeKey(weather, "temperature"))?.toFloatOrNull()?.let { "${it.roundToInt()}°" }.orEmpty()
