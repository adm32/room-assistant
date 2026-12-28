package com.example.ava.hub

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Everything the home screen shows. A computer at home sends it, see [HubLink]. */
@Serializable
data class HubState(
    /** The widgets in their order, two of them share a page. */
    val widgets: List<String> = listOf("batteries", "home"),
    val batteries: List<HubBattery> = emptyList(),
    val things: List<HubThing> = emptyList(),
    /** Widgets with four rings, by their name in [widgets]. */
    val gauges: Map<String, HubGauges> = emptyMap(),
    /** Widgets with four numbers and a week of bars, by their name in [widgets]. */
    val numbers: Map<String, HubNumbers> = emptyMap(),
    /** Widgets with a large week of bars, by their name in [widgets]. */
    val weeks: Map<String, HubWeek> = emptyMap(),
    val media: HubMedia? = null,
    /** The names of the apps to begin with. */
    val apps: List<String> = emptyList(),
    val links: List<HubPage> = emptyList(),
    /** What Home Assistant calls the weather, for example weather.home. */
    val weather: String = "",
    /** The values that make each LED strip white, as 0xRRGGBB. */
    val whites: List<Int> = emptyList(),
    /** A film or a game fills the computer's screen, so nothing else should shine. */
    val isBusy: Boolean = false,
    /** Whether this phone can be the mouse of the computer. */
    val takesMouse: Boolean = false,
    /** What turns the computer on, for example button.pc. */
    val starts: String = ""
)

/** How the trackpad feels. */
@Serializable
data class MouseOptions(
    /** From 1 to 10. */
    val pointerSpeed: Float = 5f,
    val scrollSpeed: Float = 5f,
    val isNatural: Boolean = true,
    val isLefty: Boolean = false,
    /** A short tick for each click. */
    val ticks: Boolean = true
)

@Serializable
data class HubBattery(
    val id: String,
    val name: String,
    /** The drawing: iphone, android, tablet, laptop, watch, buds and so on. */
    val art: String = "battery",
    val level: Int = 0,
    val isCharging: Boolean = false,
    val isOld: Boolean = false
)

/** A lamp or a plug. */
@Serializable
data class HubThing(
    val id: String,
    val name: String,
    /** The drawing: strip, light, screen or plug. */
    val art: String = "plug",
    val isOn: Boolean = false,
    val isGone: Boolean = false,
    /** What a light shines with as 0xRRGGBB, null if it can't change its colour. */
    val color: Int? = null,
    /** 1 to 100, null if it can't be dimmed. */
    val brightness: Int? = null
) {
    val isLamp get() = art == "strip" || art == "light"
    val hasMore get() = (color != null || brightness != null) && !isGone
}

@Serializable
data class HubGauge(
    val art: String,
    /** How full the ring is, 0 to 1. */
    val share: Float = 0f,
    val text: String = "–"
)

@Serializable
data class HubGauges(
    val title: String,
    val note: String = "",
    val rings: List<HubGauge> = emptyList()
)

@Serializable
data class HubNumbers(
    val title: String,
    val note: String = "",
    /** Whether the note is a warning (amber) or a problem (red). */
    val noteLevel: Int = 0,
    /** Null if nobody knows, otherwise whether the website answers. */
    val isUp: Boolean? = null,
    val values: List<String> = emptyList(),
    val labels: List<String> = emptyList(),
    val urgent: List<Boolean> = emptyList(),
    val week: List<Float> = emptyList(),
    /** Opened when the widget is tapped. */
    val url: String = ""
)

@Serializable
data class HubWeek(
    val title: String,
    val note: String = "",
    val days: List<Float> = emptyList(),
    /** What fills a bar at least. */
    val least: Float = 1f
)

@Serializable
data class HubMedia(
    val title: String = "",
    val artist: String = "",
    val app: String = "",
    val isPlaying: Boolean = false,
    /** The name of the picture that was sent for it, empty if there is none. */
    val cover: String = ""
)

@Serializable
data class HubPage(val name: String, val url: String)

/** What the assistant does right now. */
enum class AssistantPhase { HIDDEN, LISTENING, THINKING, SPEAKING, PROBLEM }

data class AssistantView(
    val phase: AssistantPhase = AssistantPhase.HIDDEN,
    val heard: String = "",
    val answer: String = ""
)

internal val hubJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/** A timer that was set by voice. All times are in milliseconds. */
data class IslandTimer(
    val name: String,
    val total: Long,
    /** When it ends, null while it is paused and when it is over. */
    val endsAt: Long? = null,
    val left: Long = 0
) {
    val isRinging get() = endsAt == null && left <= 0

    fun leftAt(now: Long) = if (endsAt == null) left else (endsAt - now).coerceAtLeast(0)
}

/** The battery of this phone, shown for a moment when something happens to it. */
data class IslandCharge(val level: Int, val isCharging: Boolean)

/** What goes on right now, for the island around the camera. */
data class Island(
    val timer: IslandTimer? = null,
    val media: HubMedia? = null,
    val charge: IslandCharge? = null,
    val isMuted: Boolean = false
)
