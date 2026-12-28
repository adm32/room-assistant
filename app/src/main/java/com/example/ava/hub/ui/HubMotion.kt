package com.example.ava.hub.ui

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs

/** A spring like SwiftUI's: [response] is how many seconds a swing takes, and with a [damping] of 1 it doesn't go too far. */
fun <T> swing(response: Float, damping: Float = 1f, threshold: T? = null): SpringSpec<T> {
    val speed = 2 * PI.toFloat() / response
    return spring(damping, speed * speed, threshold)
}

/** A flick this fast, in parts per second, counts more than where the finger let go. */
private const val FLICK = 0.9f

/** From 0 to 1 while [value] goes from [from] to [to], softly at both ends. */
internal fun smooth(from: Float, to: Float, value: Float): Float {
    val v = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return v * v * (3 - 2 * v)
}

internal fun mix(from: Float, to: Float, part: Float) = from + (to - from) * part

/**
 * Something between closed (0) and open (1). It follows the finger, and then it swings to the end where the
 * finger was going, as fast as that was. Everything that moves with it reads [at] while it is drawn, so
 * nothing has to be composed again.
 */
@Stable
class Pull internal constructor(private val scope: CoroutineScope) {
    var at by mutableFloatStateOf(0f)
        private set
    private var moves: Job? = null
    private var end: Float? = 0f

    /** The finger moved by this part of the way. */
    fun by(part: Float) {
        moves?.cancel()
        end = null
        // it gets harder beyond the end
        at = (at + if (at >= 1 && part > 0) part * 0.2f else part).coerceIn(0f, 1.12f)
    }

    /** The finger let go. Returns whether it opens. */
    fun letGo(speed: Float): Boolean {
        val isOpening = if (abs(speed) > FLICK) speed > 0 else at > 0.5f
        go(isOpening, speed)
        return isOpening
    }

    fun go(isOpening: Boolean, speed: Float = 0f) {
        val to = if (isOpening) 1f else 0f
        if (end == to) return
        end = to
        moves?.cancel()
        moves = scope.launch {
            animate(at, to, speed, if (isOpening) swing(0.4f, 0.88f, 0.0005f) else swing(0.34f, 1f, 0.0005f)) { value, _ ->
                at = value.coerceAtLeast(0f)
            }
        }
    }

    /** At once, for what nobody sees. */
    fun jump(isOpen: Boolean) {
        moves?.cancel()
        end = if (isOpen) 1f else 0f
        at = if (isOpen) 1f else 0f
    }
}

@Composable
internal fun rememberPull(): Pull {
    val scope = rememberCoroutineScope()
    return remember { Pull(scope) }
}
