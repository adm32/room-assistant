package com.example.ava.services

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.delay
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val SHORTEST_PAUSE = 1.seconds
private val LONGEST_PAUSE = 1.minutes

/**
 * Closes what [start] returned and starts it again whenever one of its jobs fails unexpectedly, until
 * this is cancelled. Otherwise the error would end the app, and Android takes longer to bring it back
 * every time. [start] has to launch its jobs in the context that it gets.
 */
suspend fun <T : AutoCloseable> keepRunning(
    context: CoroutineContext,
    onError: (Throwable) -> Unit,
    start: suspend (CoroutineContext) -> T
) {
    var pause = SHORTEST_PAUSE
    while (true) {
        val hasFailed = CompletableDeferred<Unit>()
        val startedAt = TimeSource.Monotonic.markNow()
        val running = start(context + CoroutineExceptionHandler { _, error ->
            onError(error)
            hasFailed.complete(Unit)
        })
        hasFailed.await()
        runCatching { running.close() }.onFailure(onError)
        if (startedAt.elapsedNow() > LONGEST_PAUSE) pause = SHORTEST_PAUSE
        delay(pause)
        // An error that comes back at once shouldn't keep the phone busy
        pause = minOf(pause * 2, LONGEST_PAUSE)
    }
}
