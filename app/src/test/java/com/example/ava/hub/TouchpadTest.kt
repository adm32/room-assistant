package com.example.ava.hub

import com.example.ava.hub.ui.Finger
import com.example.ava.hub.ui.MouseHands
import com.example.ava.hub.ui.Swipe
import com.example.ava.hub.ui.Touchpad
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TouchpadTest {
    private val clicks = mutableListOf<Any>()
    private var x = 0f
    private var y = 0f
    private var wheel = 0f
    private var sideways = 0f
    private var zoomed = 0f
    private val pad = Touchpad(object : MouseHands {
        override fun move(dx: Float, dy: Float) {
            x += dx
            y += dy
        }

        override fun scroll(x: Float, y: Float) {
            sideways += x
            wheel += y
        }

        override fun zoom(by: Float) {
            zoomed += by
        }

        override fun click(button: Int) {
            clicks += button
        }

        override fun hold(isDown: Boolean) {
            clicks += if (isDown) "down" else "up"
        }

        override fun swipe(direction: Swipe) {
            clicks += direction
        }
    })
    private var now = 1000L

    private fun fingers(vararg at: Pair<Int, Int>, id: Long = 0) = at.mapIndexed { i, (x, y) -> Finger(id + i, x.toFloat(), y.toFloat()) }
    private fun touch(vararg at: Pair<Int, Int>, after: Long = 8, id: Long = 0) {
        now += after
        pad.touch(fingers(*at, id = id), now)
    }

    /** Lets time go by. */
    private fun rest(ms: Long) = repeat((ms / 8).toInt()) {
        now += 8
        pad.pass(now)
    }

    private fun flick(speed: Int) {
        for (step in 0..10) touch(100 to 100 + step * speed, 160 to 100 + step * speed)
        touch(160 to 100 + 10 * speed, id = 1, after = 4)
        touch(after = 6)
    }

    @Test
    fun should_click_with_taps() {
        touch(100 to 100)
        touch(after = 60)
        touch(100 to 100, 150 to 100, after = 500)
        touch(100 to 100)
        touch()
        touch(100 to 100, 150 to 100, 200 to 100, after = 500)
        touch()
        assertEquals(listOf<Any>(0, 1, 2), clicks)
        assertEquals(0f, x)
    }

    @Test
    fun should_not_click_after_a_long_touch() {
        touch(100 to 100)
        touch(after = 400)
        assertTrue(clicks.isEmpty())
    }

    @Test
    fun should_move_faster_with_a_fast_finger() {
        for (step in 0..40) touch(100 + step to 100, after = 16)
        touch()
        val slow = x
        x = 0f
        for (step in 0..4) touch(100 + step * 10 to 100, after = 8, id = 5)
        touch()
        assertTrue(slow in 30f..60f, "slowly it moved by $slow")
        assertTrue(x > 1.5f * slow, "fast it moved by $x")
        assertEquals(0f, y)
    }

    @Test
    fun should_drag_after_a_tap() {
        touch(100 to 100)
        touch(after = 60)
        touch(100 to 100, after = 100)
        rest(200)
        assertTrue(pad.isDragging)
        for (step in 1..10) touch(100 to 100 + step * 3)
        touch()
        assertEquals(listOf<Any>(0, "down", "up"), clicks)
        assertTrue(y > 20f)
    }

    @Test
    fun should_double_click() {
        repeat(2) {
            touch(100 to 100, after = 90)
            touch(after = 50)
        }
        assertEquals(listOf<Any>(0, 0), clicks)
    }

    @Test
    fun should_scroll_with_two_fingers() {
        for (step in 0..20) touch(100 to 100 + step * 2, 160 to 100 + step * 2, after = 16)
        assertTrue(wheel > 60f, "it turned the wheel by $wheel")
        assertEquals(0f, sideways)
        assertEquals(0f, y)
        pad.isNatural = false
        wheel = 0f
        for (step in 20..40) touch(100 to 100 + step * 2, 160 to 100 + step * 2, after = 16)
        assertTrue(wheel < -60f)
    }

    /** That was the worst problem of the old one: it only scrolled from then on. */
    @Test
    fun should_move_the_pointer_again_after_scrolling() {
        flick(1)
        rest(2000)
        // one of the two fingers is never reported as gone, but it isn't among those that are there now
        touch(200 to 200, 260 to 200, id = 10)
        touch(300 to 300, id = 20, after = 500)
        for (step in 1..20) touch(300 + step * 2 to 300, id = 20)
        assertTrue(x > 20f, "the pointer moved by $x")
        assertEquals(0f, sideways)
    }

    @Test
    fun should_let_the_finger_that_is_left_move_the_pointer() {
        for (step in 0..10) touch(100 to 100 + step, 160 to 100 + step, after = 16)
        val turned = wheel
        for (step in 0..5) touch(160 to 110 + step, id = 1, after = 8)
        assertEquals(0f, y, "at first the other finger is only being lifted")
        for (step in 5..40) touch(160 to 110 + step, id = 1, after = 16)
        assertTrue(y > 10f, "the pointer moved by $y")
        assertEquals(turned, wheel)
        touch()
        touch(100 to 100, 160 to 100, after = 900, id = 30)
        touch(160 to 100, after = 90, id = 31)
        for (step in 1..30) touch(160 + step to 100, after = 16, id = 31)
        assertTrue(x > 10f, "without a scroll before it moved by $x")
    }

    @Test
    fun should_go_on_scrolling_after_a_flick_and_stop_with_a_touch() {
        flick(8)
        assertTrue(pad.isWaiting)
        val began = wheel
        rest(200)
        val later = wheel
        assertTrue(later > began + 100, "it went on by ${later - began}")
        touch(100 to 100)
        touch(after = 50)
        rest(200)
        assertEquals(later, wheel)
        assertTrue(clicks.isEmpty(), "the touch that stops it doesn't click")
    }

    @Test
    fun should_stop_by_itself() {
        flick(8)
        rest(6000)
        assertFalse(pad.isWaiting)
    }

    @Test
    fun should_scroll_further_with_each_flick() {
        flick(5)
        rest(120)
        val one = wheel
        flick(5)
        rest(120)
        val two = wheel - one
        assertTrue(two > 1.25f * one, "$one and then $two")
    }

    @Test
    fun should_zoom_with_a_pinch() {
        for (step in 0..20) touch(150 - step * 2 to 300, 200 + step * 2 to 300, after = 16)
        touch()
        assertTrue(zoomed > 100f, "it zoomed by $zoomed")
        assertEquals(0f, wheel)
    }

    @Test
    fun should_swipe_once_with_three_fingers() {
        for (step in 0..20) touch(100 to 500 - step * 8, 160 to 500 - step * 8, 220 to 500 - step * 8)
        touch()
        assertEquals(listOf<Any>(Swipe.UP), clicks)
        assertEquals(0f, wheel)
    }

    @Test
    fun should_let_go_when_the_touch_is_taken_away() {
        touch(100 to 100)
        touch(after = 60)
        touch(100 to 100, after = 100)
        rest(200)
        pad.cancel()
        assertEquals(listOf<Any>(0, "down", "up"), clicks)
        touch(100 to 100, after = 20)
        for (step in 1..10) touch(100 to 100 + step * 3)
        touch()
        assertEquals(3, clicks.size)
    }
}
