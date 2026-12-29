package com.example.ava.hub.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** What the computer's mouse should do. */
internal interface MouseHands {
    fun move(dx: Float, dy: Float)

    /** Positive scrolls right and up, 120 is one notch of a wheel. */
    fun scroll(x: Float, y: Float)

    /** Positive comes closer, 120 is one step. */
    fun zoom(by: Float)

    /** 0 is the left button, 1 the right one and 2 the middle one. */
    fun click(button: Int)

    /** Holds the left button down, or lets go of it. */
    fun hold(isDown: Boolean)

    /** Three fingers swiped in this direction. */
    fun swipe(direction: Swipe)
}

internal enum class Swipe { UP, DOWN, LEFT, RIGHT }

/** A finger on the trackpad, in dp. */
internal class Finger(val id: Long, val x: Float, val y: Float)

/** From 1 to 10. */
internal const val USUAL_SPEED = 5f

/** A finger that moves less than this only taps, in dp. */
private const val STILL = 7f

/** A tap is shorter than this, in milliseconds. */
private const val TAP = 260L
private const val SECOND_TAP_WITHIN = 300L
private const val HOLDS_AFTER = 180L

/** One of two fingers is always lifted a little later. It moves the pointer only after this. */
private const val STAYS_AFTER = 120L
private const val PINCH = 13f
private const val SWIPE = 46f

/** A scroll goes on by itself if it was faster than this, in dp per millisecond. */
private const val THROW = 0.25f
private const val ENDS_BELOW = 0.02f

/**
 * What fingers on a trackpad mean. It is told where all fingers are each time one of them changes, so no finger
 * can be forgotten here: that would make it scroll with a single one. Times are in milliseconds.
 */
internal class Touchpad(private val hands: MouseHands) {
    var pointerSpeed = USUAL_SPEED
    var scrollSpeed = USUAL_SPEED

    /** What is under the fingers moves with them, like on a phone. */
    var isNatural = true

    private enum class Mode { NOTHING, MOVE, SECOND_TAP, DRAG, TWO, SCROLL, ZOOM, AFTER_SCROLL, THREE, DONE }

    private var mode = Mode.NOTHING
    private var fingers = emptyMap<Long, Finger>()
    private var most = 0
    private var beganAt = 0L
    private var changedAt = 0L
    private var tappedAt = Long.MIN_VALUE / 2
    private var far = 0f
    private var wayX = 0f
    private var wayY = 0f
    private var pinch = 0f
    private var fast = 0f

    // what it scrolls by itself after the fingers are gone
    private var speedX = 0f
    private var speedY = 0f
    private var movedAt = 0L
    private var isRolling = false
    private var rolledAt = 0L
    private var lasts = 0f

    /** Several flicks one after the other get faster. */
    private var flicks = 1f
    private var hasStopped = false

    val isDragging get() = mode == Mode.DRAG

    /** Whether [pass] has something to do as time goes by. */
    val isWaiting get() = isRolling || mode == Mode.SECOND_TAP

    fun touch(now: List<Finger>, at: Long) {
        // completely other fingers: what the ones before did has ended, even if nobody said so
        if (now.isNotEmpty() && fingers.isNotEmpty() && now.none { it.id in fingers }) cancel()
        val before = fingers
        fingers = now.associateBy { it.id }
        if (before.isEmpty() && now.isEmpty()) return
        if (before.isEmpty()) begin(at)
        if (fingers.keys != before.keys) count(before.size, at)
        val both = now.mapNotNull { finger -> before[finger.id]?.let { it to finger } }
        if (both.isNotEmpty()) go(both, at)
        if (now.isEmpty()) end(at)
    }

    /** The touch was taken away, for example by a call. It counts as nothing. */
    fun cancel() {
        if (mode == Mode.DRAG) hands.hold(false)
        fingers = emptyMap()
        mode = Mode.NOTHING
        isRolling = false
        tappedAt = Long.MIN_VALUE / 2
    }

    /** Time went by. */
    fun pass(at: Long) {
        if (mode == Mode.SECOND_TAP && at - beganAt >= HOLDS_AFTER) drag()
        if (isRolling) roll(at)
    }

    private fun begin(at: Long) {
        hasStopped = isRolling && hypot(speedX, speedY) > THROW
        isRolling = false
        most = 0
        far = 0f
        fast = 0f
        beganAt = at
        mode = if (at - tappedAt < SECOND_TAP_WITHIN) Mode.SECOND_TAP else Mode.MOVE
    }

    private fun count(before: Int, at: Long) {
        val count = fingers.size
        changedAt = at
        wayX = 0f
        wayY = 0f
        pinch = 0f
        if (count > before) {
            most = max(most, count)
            when {
                mode == Mode.DRAG -> Unit
                count == 2 -> mode = Mode.TWO
                count >= 3 && mode != Mode.SCROLL && mode != Mode.ZOOM -> mode = Mode.THREE
            }
        } else if (count == 1) when (mode) {
            Mode.SCROLL -> {
                if (at - movedAt < 60 && hypot(speedX, speedY) > THROW) rolls(at)
                mode = Mode.AFTER_SCROLL
            }

            Mode.ZOOM -> mode = Mode.AFTER_SCROLL
            Mode.THREE -> mode = Mode.DONE
            else -> Unit
        }
    }

    private fun go(both: List<Pair<Finger, Finger>>, at: Long) {
        val steps = both.map { (old, new) -> new.x - old.x to new.y - old.y }
        // while something is dragged, a second finger may lie on the pad
        val (dx, dy) = if (mode == Mode.DRAG) steps.maxBy { hypot(it.first, it.second) }
        else steps.sumOf { it.first.toDouble() }.toFloat() / steps.size to steps.sumOf { it.second.toDouble() }.toFloat() / steps.size
        val closer = if (both.size == 2) spread(both.map { it.second }) - spread(both.map { it.first }) else 0f
        if (dx == 0f && dy == 0f && closer == 0f) return
        val ms = (at - movedAt).coerceIn(4, 40).toFloat()
        movedAt = at
        far += max(hypot(dx, dy), abs(closer) / 2)
        wayX += dx
        wayY += dy
        pinch += closer
        when (mode) {
            // else a tap would also move the pointer
            Mode.MOVE -> if (far >= if (at - beganAt > TAP) 2f else STILL) move(dx, dy, ms)
            Mode.SECOND_TAP -> if (far >= STILL) {
                drag()
                move(dx, dy, ms)
            }

            Mode.DRAG -> move(dx, dy, ms)
            Mode.TWO -> if (both.size < 2) stay(at) else two(at)
            Mode.SCROLL -> if (both.size >= 2) scroll(dx, dy, ms)
            Mode.ZOOM -> hands.zoom(closer * 3f)
            Mode.THREE -> swipe()
            Mode.AFTER_SCROLL -> stay(at)
            Mode.NOTHING, Mode.DONE -> Unit
        }
    }

    private fun stay(at: Long) {
        if (at - changedAt <= STAYS_AFTER || hypot(wayX, wayY) <= STILL) return
        isRolling = false
        fast = 0f
        mode = Mode.MOVE
    }

    private fun spread(two: List<Finger>) = hypot(two[0].x - two[1].x, two[0].y - two[1].y)

    /** Two fingers can scroll or zoom. The first few steps decide it. */
    private fun two(at: Long) {
        val way = hypot(wayX, wayY)
        if (abs(pinch) >= PINCH && abs(pinch) > way * 1.6f) {
            mode = Mode.ZOOM
            hands.zoom(pinch * 3f)
        } else if (way >= STILL && way > abs(pinch) * 0.6f) {
            mode = Mode.SCROLL
            // the next flick in the same direction makes it faster
            val isNext = at - rolledAt < 400 && speedX * wayX + speedY * wayY > 0
            flicks = if (isNext) min(flicks + 0.45f, 3f) else 1f
            speedX = 0f
            speedY = 0f
            scroll(wayX, wayY, 16f)
        }
    }

    private fun move(dx: Float, dy: Float, ms: Float) {
        // slow is exact, fast goes across the whole screen. The speed is smoothed, or the pointer would tremble
        val now = hypot(dx, dy) / ms
        fast += (now - fast) * if (now > fast) 0.6f else 0.35f
        val gain = (0.35f + pointerSpeed * 0.19f) * (1 + (max(0f, fast - 0.15f) * 1.7f).coerceAtMost(3f))
        hands.move(dx * gain, dy * gain)
    }

    private fun scroll(dx: Float, dy: Float, ms: Float) {
        val share = min(1f, ms / 45f)
        speedX += (dx / ms - speedX) * share
        speedY += (dy / ms - speedY) * share
        turn(dx, dy)
    }

    private fun turn(dx: Float, dy: Float) {
        val speed = hypot(speedX, speedY)
        val gain = 2.8f * (0.3f + scrollSpeed * 0.14f) * (1 + ((speed - 0.3f) * 1.2f).coerceIn(0f, 3f)) * flicks
        val way = if (isNatural) 1 else -1
        // mostly up and down means only up and down
        val isStraight = abs(speedY) > 2.5f * abs(speedX)
        hands.scroll(if (isStraight) 0f else -dx * gain * way, dy * gain * way)
    }

    private fun rolls(at: Long) {
        isRolling = true
        rolledAt = at
        lasts = 320f + 420f * ((hypot(speedX, speedY) - 0.4f) / 2f).coerceIn(0f, 1f)
    }

    private fun roll(at: Long) {
        val ms = (at - rolledAt).coerceIn(0, 40).toFloat()
        rolledAt = at
        if (ms <= 0) return
        turn(speedX * ms, speedY * ms)
        val slower = exp(-ms / lasts)
        speedX *= slower
        speedY *= slower
        if (hypot(speedX, speedY) < ENDS_BELOW) isRolling = false
    }

    private fun swipe() {
        if (max(abs(wayX), abs(wayY)) < SWIPE) return
        mode = Mode.DONE
        hands.swipe(
            if (abs(wayX) > abs(wayY)) if (wayX > 0) Swipe.RIGHT else Swipe.LEFT
            else if (wayY > 0) Swipe.DOWN else Swipe.UP
        )
    }

    private fun drag() {
        mode = Mode.DRAG
        hands.hold(true)
    }

    private fun end(at: Long) {
        val isTap = far < STILL && at - beganAt < TAP
        val was = mode
        mode = Mode.NOTHING
        tappedAt = Long.MIN_VALUE / 2
        when {
            was == Mode.DRAG -> hands.hold(false)
            was == Mode.SCROLL && at - movedAt < 60 && hypot(speedX, speedY) > THROW -> rolls(at)
            // a touch that stops the scrolling does nothing else, like on a phone
            isTap && !hasStopped && was != Mode.DONE -> {
                hands.click(if (most <= 1) 0 else if (most == 2) 1 else 2)
                if (most == 1) tappedAt = at
            }
        }
    }
}
