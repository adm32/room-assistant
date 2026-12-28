package com.example.ava.hub

import android.content.Context
import com.example.ava.esphome.voiceassistant.VoiceAssistant
import com.example.ava.hub.ui.HubActions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A lamp needs a moment to answer, until then the home screen shows what was asked for. */
private val ANSWERS_WITHIN = 5.seconds

/** How often a colour is sent while a finger moves over the wheel. */
private val SHINES_EVERY = 150.milliseconds
private val KEEPS_EVERY = 1.minutes

/**
 * Knows what the home screen shows and does what is tapped there. It works together with a computer,
 * see [HubLink], and with Home Assistant, see [HomeStates].
 */
@Singleton
class Hub @Inject constructor(@ApplicationContext private val context: Context) : HubActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = HubStore(File(context.filesDir, "hub"))
    private val link = HubLink(scope, greeting = { listOf(hello(), shown()) }, onMessage = store::receive)
    private val isStarted = AtomicBoolean()
    private val pressed = MutableStateFlow<Map<String, HubThing>>(emptyMap())
    private val shines = Channel<HubThing>(1, BufferOverflow.DROP_OLDEST)
    private val voiceAssistant = MutableStateFlow<VoiceAssistant?>(null)

    /** Lamps, batteries and the weather, straight from Home Assistant. */
    val home = HomeStates(store.state.map { it.homeKeys() }.distinctUntilChanged())
    val wallpaper = store.wallpaper
    val cover = store.cover

    /** Whether the home screen is what the user looks at. */
    val isInFront = MutableStateFlow(false)

    /** Only a faint clock is on, so the computer needn't measure anything. */
    val isDark = MutableStateFlow(false)
    private val isSeen = combine(isInFront, isDark) { isInFront, isDark -> isInFront && !isDark }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val state = combine(store.state, link.isConnected, home.values, pressed) { state, isPcOn, values, pressed ->
        (if (isPcOn) state else state.withoutPc()).withHome(values).withPressed(pressed)
    }.stateIn(scope, SharingStarted.Eagerly, HubState())

    val temperature = combine(store.state, home.values) { state, values -> values.temperature(state.weather) }
        .stateIn(scope, SharingStarted.Eagerly, "")

    val assistant = voiceAssistant.flatMapLatest { it?.views() ?: flowOf(AssistantView()) }
        .stateIn(scope, SharingStarted.Eagerly, AssistantView())

    /** How loud somebody speaks to the assistant, from 0 to 1. */
    val level get() = voiceAssistant.value?.level ?: 0f

    /** Called when the home screen is opened. Nothing listens on the network before that. */
    fun start() {
        if (isStarted.getAndSet(true)) return
        scope.launch(Dispatchers.IO) {
            store.load()
            link.start()
            while (true) {
                delay(KEEPS_EVERY)
                store.save()
            }
        }
        scope.launch { isSeen.drop(1).collect { link.send(shown()) } }
        scope.launch {
            for (thing in shines) {
                tell(thing)
                delay(SHINES_EVERY)
            }
        }
    }

    fun use(assistant: VoiceAssistant?) {
        voiceAssistant.value = assistant
    }

    override fun switch(thing: HubThing) {
        val new = thing.copy(isOn = !thing.isOn)
        press(new)
        val action = if (new.isOn) "turn_on" else "turn_off"
        link.send(buildJsonObject {
            put("do", action)
            put("id", new.id)
        }) || home.send(mapOf("action" to action, "entity_id" to new.id))
    }

    override fun shine(thing: HubThing, color: Int?, brightness: Int?) {
        val now = pressed.value[thing.id] ?: thing
        val new = now.copy(
            isOn = true, color = color ?: now.color ?: thing.color, brightness = brightness ?: now.brightness ?: thing.brightness
        )
        press(new)
        shines.trySend(new)
    }

    private fun tell(thing: HubThing) {
        link.send(buildJsonObject {
            put("do", "shine")
            put("id", thing.id)
            thing.color?.let { put("color", it) }
            thing.brightness?.let { put("brightness", it) }
        }) || home.send(buildMap {
            put("action", "turn_on")
            put("entity_id", thing.id)
            thing.color?.let { put("color", "%06x".format(it)) }
            thing.brightness?.let { put("brightness", it.toString()) }
        })
    }

    override fun media(what: String) {
        link.send(buildJsonObject { put("do", what) })
    }

    private fun press(thing: HubThing) {
        pressed.update { it + (thing.id to thing) }
        scope.launch {
            delay(ANSWERS_WITHIN)
            pressed.update { if (it[thing.id] === thing) it - thing.id else it }
        }
    }

    private fun hello(): JsonObject = buildJsonObject {
        putJsonObject("hello") {
            val (width, height) = context.screenSize()
            put("width", width)
            put("height", height)
            // the computer doesn't have to send a picture again
            put("wallpaper", store.wallpaper.value?.name.orEmpty())
            put("cover", store.cover.value?.name.orEmpty())
        }
    }

    private fun shown() = buildJsonObject { put("shown", isSeen.value) }
}

/** What is still true when the computer is off. */
internal fun HubState.withoutPc() = copy(
    gauges = gauges.mapValues { (_, it) ->
        it.copy(note = "PC is off", rings = it.rings.map { ring -> ring.copy(share = 0f, text = "–") })
    },
    numbers = numbers.mapValues { (_, it) -> it.copy(note = "PC is off", noteLevel = 0, isUp = null) },
    media = null,
    isBusy = false
)

internal fun HubState.withPressed(pressed: Map<String, HubThing>) =
    if (pressed.isEmpty()) this
    else copy(things = things.map { thing ->
        val new = pressed[thing.id] ?: return@map thing
        thing.copy(isOn = new.isOn, color = new.color, brightness = new.brightness)
    })
