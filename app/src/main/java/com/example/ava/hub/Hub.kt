package com.example.ava.hub

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import com.example.ava.esphome.voiceassistant.VoiceAssistant
import com.example.ava.hub.ui.HubActions
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.HubMemory
import com.example.ava.hub.ui.HubSheet
import com.example.ava.hub.ui.HubWallpaper
import com.example.ava.leds.LedStrip
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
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
class Hub @Inject constructor(
    @ApplicationContext private val context: Context, private val settings: HubSettingsStore, private val phone: PhoneMedia
) : HubActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = HubStore(File(context.filesDir, "hub"))
    private val link: HubLink = HubLink(scope, greeting = { listOf(hello(), shown()) }) { if (!mouse.hear(it)) store.receive(it) }

    /** This phone as the mouse of the computer. */
    internal val mouse: PcMouse = PcMouse(scope, File(context.noBackupFilesDir, "mouse"), link.isConnected, link::send) {
        val starts = store.state.value.starts
        starts.isNotEmpty() && home.send(mapOf("action" to "press", "entity_id" to starts))
    }
    private val _isStarted = MutableStateFlow(false)

    /** Whether this phone uses the home screen. Nothing of it shows up before that. */
    val isStarted = _isStarted.asStateFlow()
    private val pressed = MutableStateFlow<Map<String, HubThing>>(emptyMap())
    private val shines = Channel<HubThing>(1, BufferOverflow.DROP_OLDEST)
    private val voiceAssistant = MutableStateFlow<VoiceAssistant?>(null)

    /** Lamps, batteries and the weather, straight from Home Assistant. */
    val home = HomeStates(store.state.map { it.homeKeys() }.distinctUntilChanged())
    val wallpaper = store.wallpaper
    val cover = store.cover

    /** The home screen and the always-on display turn into each other, so they share what is open. */
    val sheet = HubSheet()
    val memory = HubMemory()
    internal var onHome = emptyList<String>()

    /** Also true after the screen was turned off while the home screen was open. */
    @Volatile
    internal var isHomeInFront = false

    private val preparing = Mutex()
    private var prepared: Pair<String, HubWallpaper>? = null

    /** The last one, so that a screen has it at once. */
    val shownWallpaper get() = prepared?.second
    private val screens = LinkedHashMap<Any, HubLook>()
    private val _look = MutableStateFlow<HubLook?>(null)

    /** How the home screen looks right now, null while the user looks at something else. */
    val look = _look.asStateFlow()

    /** Whether there is an island around the camera, also above other apps. */
    val showsIsland = combine(settings.showsIsland, isStarted) { isWanted, isStarted -> isWanted && isStarted }
        .stateIn(scope, SharingStarted.Eagerly, false)

    val state = combine(store.state, link.isConnected, home.values, pressed) { state, isPcOn, values, pressed ->
        (if (isPcOn) state else state.withoutPc()).withHome(values).withPressed(pressed)
    }.stateIn(scope, SharingStarted.Eagerly, HubState())

    val temperature = combine(store.state, home.values) { state, values -> values.temperature(state.weather) }
        .stateIn(scope, SharingStarted.Eagerly, "")

    val assistant = voiceAssistant.flatMapLatest { it?.views() ?: flowOf(AssistantView()) }
        .stateIn(scope, SharingStarted.Eagerly, AssistantView())

    /** What plays on this phone, if the user allowed the island to know that. */
    val phoneSong = phone.song.stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    val island = combine(
        voiceAssistant.flatMapLatest { it?.allTimers ?: flowOf(emptyList()) }.map { it.firstOrNull()?.forIsland() },
        combine(state, phoneSong) { state, song -> songOf(song?.media, state.media.takeUnless { state.isBusy }) }
            .distinctUntilChanged().whilePlayed(),
        context.batteries().notices().onStart { emit(null) },
        voiceAssistant.flatMapLatest { it?.voiceInput?.muted ?: flowOf(false) }, ::Island
    ).stateIn(scope, SharingStarted.WhileSubscribed(5000), Island())

    /** How loud somebody speaks to the assistant, from 0 to 1. */
    val level get() = voiceAssistant.value?.level ?: 0f

    /** The LED strips of this phone. */
    @Volatile
    var strips: List<LedStrip> = emptyList()

    /** The light of the assistant has the colours of the LED strips. */
    val glow get() = strips.glow(state.value.whites).map { Color(0xFF000000L or it.toLong()) }

    /** Called when the home screen is opened. Nothing listens on the network before that. */
    fun start() {
        if (!_isStarted.compareAndSet(expect = false, update = true)) return
        scope.launch(Dispatchers.IO) {
            store.load()
            mouse.start()
            link.start()
            while (true) {
                delay(KEEPS_EVERY)
                store.save()
            }
        }
        scope.launch {
            combine(look, showsIsland) { _, _ -> shown() }.distinctUntilChanged().drop(1).collect { link.send(it) }
        }
        scope.launch {
            store.state.map { it.takesMouse }.distinctUntilChanged().collect { if (it) context.offerMouse() }
        }
        scope.launch {
            for (thing in shines) {
                tell(thing)
                delay(SHINES_EVERY)
            }
        }
    }

    /** Makes the computer's wallpaper fit this screen, or takes an evening sky if it has never sent one. */
    internal suspend fun prepareWallpaper(): HubWallpaper = withContext(Dispatchers.Default) {
        store.isLoaded.await()
        preparing.withLock {
            val picture = store.wallpaper.value
            val name = picture?.name.orEmpty()
            prepared?.let { if (it.first == name) return@withLock it.second }
            val (width, height) = context.screenSize()
            val bitmap = picture?.let { decodeToFill(it.data, width, height) } ?: eveningSky(width, height)
            bitmap.toWallpaper().also { prepared = name to it }
        }
    }

    /** Android shows its own one while an app opens or closes and when it asks for the code, so it should be the same. */
    internal suspend fun showWallpaperEverywhere() {
        if (!context.isHomeApp()) return
        prepareWallpaper()
        val (name, wallpaper) = prepared ?: return
        if (name.isNotEmpty()) context.setSystemWallpaper(settings, name, wallpaper.image.asAndroidBitmap())
    }

    /** Every screen of it tells how it looks, or null when it goes away. */
    @Synchronized
    fun show(screen: Any, look: HubLook?) {
        screens.remove(screen)
        if (look != null) screens[screen] = look
        _look.value = screens.values.lastOrNull()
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

    override fun islandMedia(what: String) {
        if (island.value.media.let { it != null && it == phoneSong.value?.media }) phone.command(what) else media(what)
    }

    override fun talk() {
        voiceAssistant.value?.wakeAssistant()
    }

    override fun stopRinging() {
        voiceAssistant.value?.stopTimer()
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

    /** The computer only measures what somebody can see, and rarely for the always-on display. */
    private fun shown() = buildJsonObject {
        val now = look.value
        put("shown", now != null && now != HubLook.DARK)
        put("calm", now == HubLook.OUTLINE)
        put("island", showsIsland.value && now != HubLook.DARK)
    }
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
