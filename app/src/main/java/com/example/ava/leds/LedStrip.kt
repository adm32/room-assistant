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
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val ATTEMPTS = 3
private val RETRY_DELAY = 1.seconds

// Connecting takes a second or more, which everyone who switches the light would have to wait for.
// The controllers accept one connection at a time though, so let go of it some day.
internal val IDLE_DISCONNECT_DELAY = 12.hours

/** The chosen colour comes back this long after the last colour to follow. */
internal val FOLLOW_TIMEOUT = 2.seconds

// Between two colours of a flow. The strips manage about 40 a second, with fewer an eye sees steps.
private val FLOW_COMMAND_PAUSE = 12.milliseconds
private val FLOW_PAUSE = 4.milliseconds

/** The time until the next look at a flow whose colour is still the same. */
private val FLOW_STILL_PAUSE = 15.milliseconds

// Bluetooth stalls now and then. A flow catches up in steps of this size, because a jump would be
// visible. It does jump when it is this far behind, after a film for example.
private val FLOW_STEP = 40.milliseconds
private val FLOW_JUMP = 1.seconds

/** A strip without power is looked for less and less often, but at least this often. */
internal val FLOW_RETRY_DELAY = 1.minutes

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
 * Keeps an LED strip in the last requested state, or goes through the colours of its flow. It can
 * also follow a stream of colours in the meantime. [state] doesn't tell where these two are. Starts
 * with the [lastState], which [remember] gets a moment after every change.
 */
class LedStrip(
    coroutineContext: CoroutineContext,
    private val model: LedModel,
    private val link: LedLink,
    private val lastState: LedState = LedState(),
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val remember: suspend (LedState) -> Unit = {}
) : AutoCloseable {
    private val scope = CoroutineScope(coroutineContext + Job(coroutineContext.job))

    // Only the latest request and colour matter, e.g. when dragging a brightness slider
    private val request = AtomicReference<LedState?>(lastState.takeIf { it.on })
    private val followed = AtomicReference<FollowedColor?>(null)
    private val news = Channel<Unit>(Channel.CONFLATED)
    private val _state = MutableStateFlow(lastState)
    val state = _state.asStateFlow()

    /** What the strip shows, null if unknown. */
    @Volatile
    private var shown: LedState? = null

    /** Unlike [state] this also tells where a flow or the colours to follow are. */
    val shownState get() = _state.value.let { if (it.on) shown?.takeIf(LedState::on) ?: it else it }

    @Volatile
    private var flowClock = FlowClock(timeSource)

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
        val previous = _state.value
        if (!state.hasColorOf(previous) || state.flow != previous.flow) colorChoices++
        if (state.flow != previous.flow) flowClock = FlowClock(timeSource)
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
        var isFollowing = false
        var isHurrying = false
        var flowPause = FLOW_PAUSE
        while (true) {
            val isFlowing = !isFollowing && _state.value.on && _state.value.flow != null
            if (isHurrying && !isFollowing && !isFlowing) {
                isHurrying = false
                runCatching { link.hurry(false) }
            }
            val hasNews = withTimeoutOrNull(
                when {
                    isFollowing -> FOLLOW_TIMEOUT
                    isFlowing -> flowPause
                    link.isConnected -> IDLE_DISCONNECT_DELAY
                    else -> Duration.INFINITE
                }
            ) { news.receive() } != null
            if (!link.isConnected) {
                shown = null
                isHurrying = false
            }
            if (!hasNews && !isFollowing && request.get() == null) {
                if (!isFlowing) {
                    disconnect()
                    continue
                }
                val target = _state.value.now()
                if (target == shown) {
                    flowPause = FLOW_STILL_PAUSE
                    continue
                }
                val isShown = attempt {
                    val commands = model.commands(target, shown)
                    link.send(commands, if (commands.size == 1) FLOW_COMMAND_PAUSE else COMMAND_PAUSE)
                    if (!isHurrying) link.hurry(true)
                    isHurrying = true
                }
                shown = target.takeIf { isShown }
                flowPause = if (isShown) FLOW_PAUSE
                else (flowPause * 2).coerceIn(RETRY_DELAY, FLOW_RETRY_DELAY)
                continue
            }
            val requested = request.getAndSet(null)
            val color = followed.getAndSet(null)
            if (!hasNews) {
                isFollowing = false
            }
            if (requested != null || !hasNews) {
                val target = requested ?: _state.value
                val look = target.now()
                if (apply(look, shown)) {
                    applied = target
                    shown = look
                    flowPause = FLOW_PAUSE
                } else {
                    shown = null
                    _state.compareAndSet(target, applied)
                }
            }
            if (color != null && _state.value.on) {
                val target = _state.value.copy(
                    red = color.red, green = color.green, blue = color.blue, flow = null
                )
                val isShown = attempt {
                    // Everything but the first one is only a colour, so it is there at once
                    val commands = model.followingCommands(target, shown)
                    link.send(commands, if (commands.size == 1) color.pause else COMMAND_PAUSE)
                    if (!isHurrying) link.hurry(true)
                    isHurrying = true
                    color.onShown()
                }
                shown = if (isShown) target else null
                isFollowing = true
                if (!isShown) delay(RETRY_DELAY)
            }
        }
    }

    /** What the strip should show at this moment. */
    private fun LedState.now() = flow?.let { withColor(it.at(flowClock.next())) } ?: this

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

/** Tells how far a flow is that starts now. */
private class FlowClock(timeSource: TimeSource) {
    private val start = timeSource.markNow()
    private var position = Duration.ZERO

    fun next(): Duration {
        val behind = start.elapsedNow() - position
        position += if (behind > FLOW_JUMP) behind else minOf(behind, FLOW_STEP)
        return position
    }
}

/** The colour comes back from Home Assistant a little rounded. */
private fun LedState.hasColorOf(other: LedState) =
    abs(red - other.red) < 0.02f && abs(green - other.green) < 0.02f && abs(blue - other.blue) < 0.02f
