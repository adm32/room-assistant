package com.example.ava.hub

import com.example.ava.hub.ui.KeyHands
import com.example.ava.hub.ui.MARK
import com.example.ava.hub.ui.Typing
import org.junit.Test
import kotlin.test.assertEquals

class TypingTest {
    private val done = mutableListOf<String>()
    private val typing = Typing(object : KeyHands {
        override fun press(keys: List<String>) {
            done += keys.joinToString("+")
        }

        override fun write(erase: Int, text: String) {
            done += "-$erase $text"
        }
    })

    private fun type(vararg texts: String): List<String> {
        done.clear()
        for (text in texts) typing.change(MARK + text)
        return done.toList()
    }

    @Test
    fun should_send_each_letter() = assertEquals(listOf("-0 a", "-0 z", "-1 "), type("a", "az", "a"))

    @Test
    fun should_replace_a_corrected_word() = assertEquals(listOf("-0 teh", "-2 he "), type("teh", "the "))

    @Test
    fun should_notice_backspace_in_an_empty_field() {
        assertEquals(MARK, typing.change(""))
        assertEquals(listOf("-1 "), done)
    }

    @Test
    fun should_press_enter_and_begin_again() {
        type("hi")
        done.clear()
        assertEquals(MARK, typing.change(MARK + "hi\n"))
        assertEquals(listOf("enter"), done)
    }

    @Test
    fun should_use_a_held_key_for_the_next_letter() {
        typing.held = setOf("ctrl")
        assertEquals(MARK, typing.change(MARK + "C"))
        assertEquals(listOf("ctrl+c"), done)
    }

    @Test
    fun should_not_leave_half_a_smiley() = assertEquals(listOf("-0 😀", "-1 😁"), type("😀", "😁"))

    @Test
    fun should_understand_a_field_that_was_replaced() {
        type("hello")
        done.clear()
        assertEquals(MARK + "bye", typing.change("bye"))
        assertEquals(listOf("-5 bye"), done)
    }

    @Test
    fun should_begin_again_after_a_long_text() = assertEquals(MARK, typing.change(MARK + "a".repeat(401)))
}
