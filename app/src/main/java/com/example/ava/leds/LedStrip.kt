package com.example.ava.leds

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private const val ATTEMPTS = 3
private val RETRY_DELAY = 1.seconds

// Connecting takes a second or more, which everyone who switches the light would have to wait for.
// The controllers accept one connection at a time though, so let go of it some day.
internal val IDLE_DISCONNECT_DELAY = 12.hours

/** The chosen colour comes back this long after the last colour to follow. */
internal val FOLLOW_TIMEOUT = 2.seconds

// A brightness slider changes the state many times
internal val REMEMBER_DELAY = 1.seconds

/**
 * A colour that is shown for a moment, for example one from a screen. Each channel is 0 to 1.
 * [pause] is the shortest time until the next one, [onShown] is called when the strip got it.
 */
class FollowedColor(
    val red: Float,
    val green: Float,
    val blue: Float,
    val pause: Duration,
    val onShown: () -> Unit = {}
)

/**
 * Keeps an LED strip in the last requested state. It can also follow a stream of colours in the
 * meantime, which [state] doesn't tell. Starts with the [lastState], which [remember] gets a moment
 * after every change.
 */
class LedStrip(
    coroutineContext: CoroutineContext,
    private val model: LedModel,
    private val link: LedLink,
    private val lastState: LedState = LedState(),
    private val remember: suspend (LedState) -> Unit = {}
) : AutoCloseable {
    private val scope = CoroutineScope(coroutineContext + Job(coroutineContext.job))

    // Only the latest request and colour matter, e.g. when dragging a brightness slider
    private val request = AtomicReference<LedState?>(lastState.takeIf { it.on })
    private val followed = AtomicReference<FollowedColor?>(null)
    private val news = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(lastState)
    val state = _state.asStateFlow()

    /** Increases when someone chooses another colour, which counts more than a colour to follow. */
    @Volatile
    var colorChoices = 0
        private set

    init {
        if (lastState.on) news.trySend(Unit)
        scope.launch { handleNews() }
        scope.launch { rememberStates() }
    }

    /** Requests a new state. [state] goes back to the previous one if the strip can't be reached. */
    fun set(state: LedState) {
        if (!state.hasColorOf(_state.value)) colorChoices++
        _state.value = state
        request.set(state)
        news.trySend(Unit)
    }

    /** Shows [color] until the next one, or until [FOLLOW_TIMEOUT]. A strip that is off stays off. */
    fun follow(color: FollowedColor) {
        followed.set(color)
        news.trySend(Unit)
    }

    private suspend fun handleNews() {
        var applied = lastState // Not the current one, a request can already have changed it
        var shown: LedState? = null // What the strip shows, null if unknown
        var isFollowing = false
        while (true) {
            val hasNews = withTimeoutOrNull(
                when {
                    isFollowing -> FOLLOW_TIMEOUT
                    link.isConnected -> IDLE_DISCONNECT_DELAY
                    else -> Duration.INFINITE
                }
            ) { news.receive() } != null
            if (!link.isConnected) shown = null
            if (!hasNews && !isFollowing && request.get() == null) {
                disconnect()
                continue
            }
            val requested = request.getAndSet(null)
            val color = followed.getAndSet(null)
            if (!hasNews) {
                isFollowing = false
                runCatching { link.hurry(false) }
            }
            if (requested != null || !hasNews) {
                val target = requested ?: _state.value
                if (apply(target, shown)) {
                    applied = target
                    shown = target
                } else {
                    shown = null
                    _state.compareAndSet(target, applied)
                }
            }
            if (color != null && _state.value.on) {
                val target = _state.value.copy(red = color.red, green = color.green, blue = color.blue)
                val isShown = attempt {
                    // Everything but the first one is only a colour, so it is there at once
                    val commands = model.followingCommands(target, shown)
                    link.send(commands, if (commands.size == 1) color.pause else COMMAND_PAUSE)
                    if (!isFollowing || shown == null) link.hurry(true)
                    color.onShown()
                }
                shown = if (isShown) target else null
                isFollowing = true
                if (!isShown) delay(RETRY_DELAY)
            }
        }
    }

    private suspend fun rememberStates() {
        var remembered: LedState? = lastState
        state.collectLatest {
            if (it == remembered) return@collectLatest
            delay(REMEMBER_DELAY)
            remembered = null // Unknown if this is cancelled while saving
            try {
                remember(it)
                remembered = it
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Can't remember the state of the LED strip")
            }
        }
    }

    private suspend fun apply(state: LedState, shown: LedState?): Boolean {
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_DELAY)
            if (attempt { link.send(model.commands(state, shown.takeIf { attempt == 0 })) }) return true
        }
        return false
    }

    /** Whether [block] succeeded. Disconnects if it didn't, so that the next one starts afresh. */
    private suspend fun attempt(block: suspend () -> Unit): Boolean {
        try {
            block()
            return true
        } catch (e: IOException) {
            Timber.w(e, "Failed to set LED strip")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Bluetooth has more ways to fail, for example a missing permission. A light must never
            // stop the voice assistant.
            Timber.e(e, "Unexpected LED strip error")
        }
        disconnect()
        return false
    }

    private fun disconnect() {
        runCatching { link.close() }.onFailure { Timber.e(it, "Failed to disconnect the LED strip") }
    }

    override fun close() {
        scope.cancel()
        disconnect()
    }
}

/** The colour comes back from Home Assistant a little rounded. */
private fun LedState.hasColorOf(other: LedState) =
    abs(red - other.red) < 0.02f && abs(green - other.green) < 0.02f && abs(blue - other.blue) < 0.02f
