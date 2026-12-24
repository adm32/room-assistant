package com.example.ava.leds

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val ATTEMPTS = 3
private val RETRY_DELAY = 1.seconds

// The controllers accept one connection at a time, so let go of it when idle.
// Otherwise the strip's own app could never connect.
internal val IDLE_DISCONNECT_DELAY = 1.minutes

/** Keeps an LED strip in the last requested state. */
class LedStrip(
    coroutineContext: CoroutineContext,
    private val model: LedModel,
    private val link: LedLink
) : AutoCloseable {
    private val scope = CoroutineScope(coroutineContext + Job(coroutineContext.job))

    // Only the latest request matters, e.g. when dragging a brightness slider
    private val requests = Channel<LedState>(Channel.CONFLATED)
    private val _state = MutableStateFlow(LedState())
    val state = _state.asStateFlow()

    init {
        scope.launch { handleRequests() }
    }

    /** Requests a new state. [state] goes back to the previous one if the strip can't be reached. */
    fun set(state: LedState) {
        _state.value = state
        requests.trySend(state)
    }

    private suspend fun handleRequests() {
        var applied = LedState() // Not the current one, a request can already have changed it
        var idleDisconnect: Job? = null
        for (requested in requests) {
            idleDisconnect?.cancel()
            if (apply(requested))
                applied = requested
            else
                _state.compareAndSet(requested, applied)
            idleDisconnect = scope.launch {
                delay(IDLE_DISCONNECT_DELAY)
                disconnect()
            }
        }
    }

    private suspend fun apply(state: LedState): Boolean {
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_DELAY)
            try {
                link.send(model.commands(state))
                return true
            } catch (e: IOException) {
                Timber.w(e, "Failed to set LED strip, attempt ${attempt + 1}")
            } catch (e: SecurityException) {
                Timber.e(e, "Missing the Bluetooth permission")
                return false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Bluetooth has more ways to fail. A light must never stop the voice assistant.
                Timber.e(e, "Unexpected LED strip error, attempt ${attempt + 1}")
            }
            disconnect()
        }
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
