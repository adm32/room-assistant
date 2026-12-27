package com.example.ava.leds

import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.util.UUID
import kotlin.math.roundToInt

/**
 * What the LED strip should show. [red], [green] and [blue] are the colour at full brightness,
 * all values range from 0 to 1. With a [flow] the colour is its first one.
 */
@Serializable
data class LedState(
    val on: Boolean = false,
    val brightness: Float = 1f,
    val red: Float = 1f,
    val green: Float = 1f,
    val blue: Float = 1f,
    val flow: LedFlow? = null
) {
    /** The state with this colour (0xRRGGBB), which stays. */
    fun withColor(color: Int) = copy(
        red = (color shr 16 and 0xff) / 255f,
        green = (color shr 8 and 0xff) / 255f,
        blue = (color and 0xff) / 255f,
        flow = null
    )

    /** Turns the strip on with the colours of [flow]. Null stops at the first of them. */
    fun withFlow(flow: LedFlow?) =
        flow?.let { withColor(it.colors.first()).copy(on = true, flow = it) } ?: copy(flow = null)
}

/**
 * The commands a family of Bluetooth LED controllers understands. Commands are bytes in hex, where
 * RR, GG and BB are replaced by the colour (0-255) and LL by the brightness (1-100). In the
 * [handshake], hh, mm, ss and dd are replaced by the time and the day of the week (1-7).
 */
class LedModel(
    val namePrefix: String,
    characteristic: String,
    private val on: String,
    private val off: String,
    private val color: String,
    private val brightness: String,
    private val handshake: List<String> = emptyList(),
    /** Identifies the model in the settings, so it must not change. */
    val id: String = namePrefix
) {
    /** The characteristic the commands are written to. */
    val characteristicUuid: UUID =
        UUID.fromString("0000$characteristic-0000-1000-8000-00805f9b34fb")

    /** Commands to send once after connecting, before the controller accepts anything else. */
    fun handshake(now: LocalDateTime = LocalDateTime.now()): List<ByteArray> =
        handshake.map { it.toCommand(now = now) }

    fun commands(state: LedState): List<ByteArray> =
        if (state.on) listOf(on, color, brightness).map { it.toCommand(state) }
        else listOf(off.toCommand())

    /**
     * Only the commands that get the strip from what it [shown] shows to [state], because each one
     * takes time. All of them if that is unknown, or if the same is asked for again: then the strip
     * probably missed something.
     */
    fun commands(state: LedState, shown: LedState?): List<ByteArray> {
        if (shown == null || !shown.on || !state.on || shown == state) return commands(state)
        val isSameColor = shown.copy(brightness = state.brightness) == state
        return listOfNotNull(
            color.takeIf { !isSameColor },
            brightness.takeIf { shown.brightness != state.brightness }
        ).map { it.toCommand(state) }
    }

    /**
     * Like [commands], for one of many colours in a row: the same one again is only the colour,
     * because everything takes so long that the strip falls behind.
     */
    fun followingCommands(state: LedState, shown: LedState?): List<ByteArray> =
        if (state.on && state == shown) listOf(color.toCommand(state)) else commands(state, shown)

    /**
     * Models with other commands, the most likely ones first. The name doesn't always tell which
     * commands a controller understands.
     */
    fun alternatives(): List<LedModel> = (listOf(this) + LED_MODELS)
        .distinctBy { it.allCommands }
        .drop(1)
        .sortedBy {
            when {
                it.namePrefix == namePrefix -> 0
                it.characteristicUuid == characteristicUuid -> 1
                else -> 2
            }
        }

    private val allCommands
        get() = listOf(characteristicUuid, on, off, color, brightness, handshake)

    companion object {
        fun forId(id: String): LedModel? = LED_MODELS.firstOrNull { it.id == id }

        /** Finds the model by the name the controller advertises, null if it isn't supported. */
        fun forName(deviceName: String): LedModel? =
            LED_MODELS.firstOrNull { deviceName.startsWith(it.namePrefix, ignoreCase = true) }
    }
}

private fun String.toCommand(
    state: LedState = LedState(),
    now: LocalDateTime = LocalDateTime.MIN
): ByteArray = split(' ').map {
    when (it) {
        "RR" -> state.red.scaledTo(255)
        "GG" -> state.green.scaledTo(255)
        "BB" -> state.blue.scaledTo(255)
        "LL" -> state.brightness.scaledTo(100).coerceAtLeast(1)
        "hh" -> now.hour
        "mm" -> now.minute
        "ss" -> now.second
        "dd" -> now.dayOfWeek.value
        else -> it.toInt(16)
    }.toByte()
}.toByteArray()

private fun Float.scaledTo(max: Int) = (coerceIn(0f, 1f) * max).roundToInt()

// Commands from https://github.com/dave-code-ruiz/elkbledom (MIT, see THIRD_PARTY.md).
// Longest prefix first, so the most specific model wins.
internal val LED_MODELS = listOf(
    LedModel(
        namePrefix = "ELK-BLEDOM0E",
        characteristic = "fff3",
        on = "7e 07 04 ff 00 01 02 01 ef",
        off = "7e 07 04 00 00 00 02 01 ef",
        color = "7e 07 05 03 RR GG BB 0a ef",
        brightness = "7e 04 01 LL 01 ff 02 01 ef",
    ),
    LedModel(
        namePrefix = "ELK-BLEDDM",
        characteristic = "fff3",
        on = "7e 04 04 f0 00 01 ff 00 ef",
        off = "7e 04 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL ff 00 ff 00 ef",
    ),
    LedModel(
        namePrefix = "ELK-BLEDOB",
        characteristic = "fff3",
        on = "7e 07 04 ff 00 01 02 01 ef",
        off = "7e 07 04 00 00 00 02 01 ef",
        color = "7e 07 05 03 RR GG BB 0a ef",
        brightness = "7e 04 01 LL 01 ff 02 01 ef",
    ),
    LedModel(
        namePrefix = "ELK-BLEDOM",
        characteristic = "fff3",
        on = "7e 00 04 f0 00 01 ff 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 00 01 LL ff 00 ff 00 ef",
    ),
    LedModel(
        namePrefix = "ELK-BLEDOM",
        characteristic = "fff3",
        on = "7e 04 04 f0 00 01 ff 00 ef",
        off = "7e 04 04 00 00 00 ff 00 ef",
        color = "7e 07 05 03 RR GG BB 0a ef",
        brightness = "7e 04 01 LL 01 ff 02 01 ef",
        id = "ELK-BLEDOM/2",
    ),
    LedModel(
        namePrefix = "ELK-BULB2",
        characteristic = "fff3",
        on = "7e 00 04 f0 00 01 ff 00 ef",
        off = "7e 00 04 01 00 00 00 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL ff 00 ff 00 ef",
    ),
    LedModel(
        namePrefix = "ELK-LAMPL",
        characteristic = "fff3",
        on = "7e 00 04 01 00 00 00 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL ff 00 ff 00 ef",
    ),
    LedModel(
        namePrefix = "LEDBLE-02",
        characteristic = "ffe1",
        on = "7e 00 04 01 00 00 00 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 00 01 LL 00 00 00 00 ef",
    ),
    LedModel(
        namePrefix = "MELK-OA10",
        characteristic = "fff3",
        on = "7e 04 04 f0 00 01 ff 00 ef",
        off = "7e 04 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL 01 ff ff 00 ef",
        handshake = listOf("7e 07 83", "7e 04 04"),
    ),
    LedModel(
        namePrefix = "MELK-OA21",
        characteristic = "fff3",
        on = "7e 04 04 f0 00 01 ff 00 ef",
        off = "7e 04 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL 01 ff ff 00 ef",
        handshake = listOf("7e 07 83", "7e 04 04"),
    ),
    LedModel(
        namePrefix = "MELK-OC10",
        characteristic = "fff3",
        on = "7e 04 04 f0 00 01 ff 00 ef",
        off = "7e 04 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL 01 ff ff 00 ef",
        handshake = listOf("7e 07 83", "7e 04 04"),
    ),
    LedModel(
        namePrefix = "MELK-OF10",
        characteristic = "fff3",
        on = "7e 04 04 f0 00 01 ff 00 ef",
        off = "7e 04 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL 01 ff ff 00 ef",
        handshake = listOf("7e 07 83", "7e 04 04"),
    ),
    LedModel(
        namePrefix = "MELK-OF21",
        characteristic = "fff3",
        on = "7e 07 04 ff 00 01 02 01 ef",
        off = "7e 07 04 00 00 00 02 01 ef",
        color = "7e 07 05 03 RR GG BB 10 ef",
        brightness = "7e 04 01 LL 01 ff 02 01 ef",
        handshake = listOf("7e 06 83 hh mm ss dd 00 ef", "7e 07 37 ff ff ff 00 ff ef"),
    ),
    LedModel(
        namePrefix = "MELK-OG10",
        characteristic = "fff3",
        on = "7e 07 04 ff 00 01 02 01 ef",
        off = "7e 07 04 00 00 00 02 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL ff 00 ff 00 ef",
        handshake = listOf("7e 07 83", "7e 04 04"),
    ),
    LedModel(
        namePrefix = "ELK-BULB",
        characteristic = "fff3",
        on = "7e 00 04 01 00 00 00 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL ff 00 ff 00 ef",
    ),
    LedModel(
        namePrefix = "JACKYLED",
        characteristic = "ffe1",
        on = "7e 04 04 01 ff ff ff 00 ef",
        off = "7e 04 04 00 00 00 00 00 ef",
        color = "7e 07 05 03 RR BB GG 00 ef",
        brightness = "7e 04 01 LL ff ff ff 00 ef",
    ),
    LedModel(
        namePrefix = "ELK-BLE",
        characteristic = "fff3",
        on = "7e 00 04 f0 00 01 ff 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL ff 00 ff 00 ef",
    ),
    LedModel(
        namePrefix = "ELK-BTC",
        characteristic = "fff3",
        on = "7e 00 04 f0 00 01 ff 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 0a ef",
        brightness = "7e 00 01 LL 00 00 00 00 ef",
    ),
    LedModel(
        namePrefix = "LEDBLE-",
        characteristic = "ffe1",
        on = "7e ff 04 01 ff ff ff ff ef",
        off = "7e ff 04 00 ff ff ff ff ef",
        color = "7e ff 05 03 RR GG BB ff ef",
        brightness = "7e ff 01 LL 00 ff ff ff ef",
    ),
    LedModel(
        namePrefix = "XROCKER",
        characteristic = "ffe1",
        on = "7b ff 04 01 ff ff ff ff bf",
        off = "7b ff 04 00 ff ff ff ff bf",
        color = "7b ff 05 03 RR GG BB ff bf",
        brightness = "7b 04 01 LL ff ff ff ff bf",
    ),
    LedModel(
        namePrefix = "LEDBLE",
        characteristic = "ffe1",
        on = "7e 00 04 01 00 00 00 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 00 01 LL 00 00 00 00 ef",
    ),
    LedModel(
        namePrefix = "LED-",
        characteristic = "ffe1",
        on = "7e 04 04 01 ff ff ff 00 ef",
        off = "7e 04 04 00 00 00 00 00 ef",
        color = "7e 07 05 03 RR BB GG 00 ef",
        brightness = "7e 04 01 LL ff ff ff 00 ef",
    ),
    LedModel(
        namePrefix = "MELK",
        characteristic = "fff3",
        on = "7e 00 04 01 00 00 00 00 ef",
        off = "7e 00 04 00 00 00 ff 00 ef",
        color = "7e 00 05 03 RR GG BB 00 ef",
        brightness = "7e 04 01 LL ff 00 ff 00 ef",
        handshake = listOf("7e 07 83", "7e 04 04"),
    ),
)
