package com.example.ava.hub

import com.example.ava.hub.ui.KeyHands
import com.example.ava.hub.ui.MouseHands
import com.example.ava.hub.ui.MousePhase
import com.example.ava.hub.ui.MouseView
import com.example.ava.hub.ui.PcWindow
import com.example.ava.hub.ui.Swipe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import kotlin.math.abs
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val MOUSE = "mouse"
private const val VOLUME = "volume"
private const val FRONT = "front"

/** A computer that knows this answers at once. */
private val ANSWERS_WITHIN = 5.seconds

/** For how long nobody has to worry that the computer isn't there. */
private val COMES_WITHIN = 2.5.seconds
private val STARTS_WITHIN = 3.minutes

/** What the computer should do, in the order it happened. Many small steps become a single one while they wait. */
internal class Touches {
    private class Step(val key: String, var x: Float, var y: Float)

    private val waiting = ArrayDeque<Any>()

    // less than one pixel is left for the next time
    private val rests = mutableMapOf<String, Pair<Float, Float>>()

    @Synchronized
    fun step(key: String, x: Float, y: Float) {
        val last = waiting.lastOrNull()
        if (last is Step && last.key == key) {
            last.x += x
            last.y += y
        } else waiting.add(Step(key, x, y))
    }

    @Synchronized
    fun add(what: JsonObject) {
        waiting.add(what)
    }

    /** Only the last one counts. */
    @Synchronized
    fun set(key: String, value: Int) {
        waiting.removeAll { it is JsonObject && it.keys == setOf(key) }
        waiting.add(buildJsonObject { put(key, value) })
    }

    @Synchronized
    fun clear() {
        waiting.clear()
        rests.clear()
    }

    /** Everything that waits, or null. */
    @Synchronized
    fun take(): JsonArray? {
        val all = buildJsonArray {
            for (one in waiting) if (one is JsonObject) add(one) else if (one is Step) {
                val (restX, restY) = rests[one.key] ?: (0f to 0f)
                val x = one.x + restX
                val y = one.y + restY
                rests[one.key] = x - x.toInt() to y - y.toInt()
                if (abs(x) >= 1 || abs(y) >= 1) addJsonObject {
                    if (one.key == ZOOM) put(one.key, y.toInt())
                    else putJsonArray(one.key) {
                        add(x.toInt())
                        add(y.toInt())
                    }
                }
            }
        }
        waiting.clear()
        return all.takeIf { it.isNotEmpty() }
    }

    companion object {
        const val MOVE = "m"
        const val WHEEL = "w"
        const val ZOOM = "z"
    }
}

/**
 * Makes this phone the mouse and keyboard of the computer at home, over the connection of the home screen.
 * Somebody has to allow it at the computer once. What is sent is encrypted, see [MouseSession].
 *
 * @param link sends a line as soon as there is time for it, false if there is no computer
 */
internal class PcMouse(
    private val scope: CoroutineScope,
    private val file: File,
    private val isConnected: Flow<Boolean>,
    private val link: (() -> String?) -> Boolean,
    private val turnOn: () -> Boolean
) : MouseHands, KeyHands {
    private val key by lazy { MouseKey.load(file) }
    private val pcFile = File(file.path + "-pc")
    private val touches = Touches()
    private val isOpen = MutableStateFlow(false)
    private val _view = MutableStateFlow(MouseView())
    val view = _view.asStateFlow()

    private var salt = ByteArray(0)

    /** Another key than the one before. The user has to look at the number then. */
    @Volatile
    private var other: Pair<ByteArray, JsonObject>? = null

    @Volatile
    private var session: MouseSession? = null

    @Volatile
    private var front: CompletableDeferred<PcWindow?>? = null
    private var starting: Job? = null

    fun start() = scope.launch {
        combine(isOpen, isConnected) { isOpen, isConnected -> isOpen to isConnected }.distinctUntilChanged()
            .collectLatest { (isOpen, isConnected) ->
                session = null
                touches.clear()
                if (!isOpen) return@collectLatest
                if (isConnected) {
                    if (_view.value.phase != MousePhase.READY) show(MousePhase.CONNECTING)
                    ask()
                    delay(ANSWERS_WITHIN)
                    if (_view.value.phase == MousePhase.CONNECTING || session == null && _view.value.phase == MousePhase.READY)
                        show(MousePhase.OLD_PC)
                } else {
                    if (_view.value.phase != MousePhase.STARTING) show(MousePhase.CONNECTING)
                    delay(COMES_WITHIN)
                    if (_view.value.phase == MousePhase.CONNECTING) show(MousePhase.NO_PC)
                }
            }
    }

    /** Somebody looks at the trackpad. */
    fun open() {
        isOpen.value = true
    }

    /** Nobody does any more, so nothing may stay pressed. */
    fun close() {
        letGo()
        link { """{"$MOUSE":{"off":true}}""" }
        isOpen.value = false
    }

    private fun ask() {
        salt = randomBytes(SALT)
        val message = buildJsonObject {
            putJsonObject(MOUSE) {
                put("key", key.public.toText())
                put("salt", salt.toText())
            }
        }.toString()
        link { message }
    }

    /** Asks again after the answer was no. */
    fun again() {
        show(MousePhase.CONNECTING)
        ask()
    }

    fun turnOnPc() {
        if (!turnOn()) return
        show(MousePhase.STARTING)
        starting?.cancel()
        starting = scope.launch {
            delay(STARTS_WITHIN)
            if (_view.value.phase == MousePhase.STARTING) show(MousePhase.NO_PC)
        }
    }

    /** Whether the message was for the mouse. */
    fun hear(message: JsonObject): Boolean {
        message[MOUSE]?.let { it as? JsonObject }?.let(::answer)
        (message[VOLUME] as? JsonObject)?.let { volume ->
            _view.update { it.copy(volume = volume.number("level") ?: it.volume, isMuted = volume.yes("isMuted")) }
        }
        (message[FRONT] as? JsonObject)?.let { front?.complete(PcWindow(it.text("id"), it.text("name"))) }
        return MOUSE in message || VOLUME in message || FRONT in message
    }

    private fun answer(mouse: JsonObject) {
        mouse.text("problem").takeIf { it.isNotEmpty() }?.let { problem ->
            _view.update { it.copy(problem = problem, problems = it.problems + 1) }
        }
        val pc = mouse.text("key").toBytes()
        when (mouse.text("state")) {
            "asking" -> if (pc != null) show(MousePhase.ASKING, codeOf(key.public, pc))
            "refused" -> {
                session = null
                show(MousePhase.REFUSED)
            }

            "on" -> if (pc != null) {
                val known = runCatching { pcFile.readText().toBytes() }.getOrNull()
                if (known == null || known.contentEquals(pc)) begin(pc, mouse)
                else {
                    other = pc to mouse
                    show(MousePhase.OTHER_PC, codeOf(key.public, pc))
                }
            }
        }
    }

    /** The other computer is fine. */
    fun trust() {
        val (pc, mouse) = other ?: return
        other = null
        begin(pc, mouse)
    }

    private fun begin(pc: ByteArray, mouse: JsonObject) {
        val secret = key.secretWith(pc) ?: return
        val pcSalt = mouse.text("salt").toBytes() ?: return
        runCatching { pcFile.writeText(pc.toText()) }
        touches.clear()
        session = MouseSession(secret, salt, pcSalt)
        starting?.cancel()
        _view.update { it.copy(phase = MousePhase.READY, code = "", name = mouse.text("name")) }
    }

    private fun show(phase: MousePhase, code: String = "") = _view.update { it.copy(phase = phase, code = code) }

    // what the hands do

    private fun send() {
        if (session != null) link { session?.let { now -> touches.take()?.let { """{"x":"${now.seal(it.toString())}"}""" } } }
    }

    private fun send(what: JsonObject) {
        if (session == null) return
        touches.add(what)
        send()
    }

    private fun step(key: String, x: Float, y: Float) {
        if (session == null) return
        touches.step(key, x, y)
        send()
    }

    override fun move(dx: Float, dy: Float) = step(Touches.MOVE, dx, dy)
    override fun scroll(x: Float, y: Float) = step(Touches.WHEEL, x, y)
    override fun zoom(by: Float) = step(Touches.ZOOM, 0f, by)
    override fun hold(isDown: Boolean) = button(0, isDown)
    override fun click(button: Int) {
        button(button, true)
        button(button, false)
    }

    fun button(button: Int, isDown: Boolean) = send(buildJsonObject {
        putJsonArray("b") {
            add(button)
            add(if (isDown) 1 else 0)
        }
    })

    override fun swipe(direction: Swipe) = press(
        when (direction) {
            Swipe.UP -> listOf("win", "tab")
            Swipe.DOWN -> listOf("win", "d")
            Swipe.LEFT -> listOf("forward")
            Swipe.RIGHT -> listOf("back")
        }
    )

    override fun press(keys: List<String>) = send(buildJsonObject { putJsonArray("k") { for (key in keys) add(key) } })

    override fun write(erase: Int, text: String) = send(buildJsonObject {
        if (erase > 0) put("x", erase)
        if (text.isNotEmpty()) put("t", text)
    })

    fun letGo() = send(buildJsonObject { put("r", true) })

    /** From 0 to 100. */
    fun volume(level: Int) {
        if (session == null) return
        _view.update { it.copy(volume = level, isMuted = false) }
        touches.set("l", level)
        send()
    }

    /** The window in front, null if the computer doesn't answer. */
    suspend fun front(): PcWindow? {
        val answer = CompletableDeferred<PcWindow?>()
        front = answer
        send(buildJsonObject { put("f", true) })
        return withTimeoutOrNull(2.5.seconds) { answer.await() }
    }

    /** Like its X, or by force if it hangs. */
    fun close(window: PcWindow, force: Boolean) = send(buildJsonObject { put(if (force) "q" else "c", window.id) })
}

private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.number(name: String) = (get(name) as? JsonPrimitive)?.intOrNull
private fun JsonObject.yes(name: String) = (get(name) as? JsonPrimitive)?.booleanOrNull == true
