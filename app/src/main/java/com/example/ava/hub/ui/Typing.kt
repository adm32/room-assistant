package com.example.ava.hub.ui

/** Nobody sees it. It lets Backspace be noticed in an empty field. */
internal const val MARK = "\u200b"

/** The field begins again after this many letters. */
private const val LONGEST = 400

/** What the computer's keyboard should do. */
internal interface KeyHands {
    /** Presses these keys together. */
    fun press(keys: List<String>)

    /** Takes away the last letters, and then writes. */
    fun write(erase: Int, text: String)
}

/**
 * Turns what happens to a text field into keys. A phone's keyboard doesn't press any: it swipes, corrects and
 * replaces words. So this only looks at what has changed at the end of the text.
 */
internal class Typing(private val hands: KeyHands) {
    private var typed = MARK

    /** Keys like Ctrl that count for the next letter. */
    var held = emptySet<String>()

    /** The field contains [now]. Returns what it should contain, which is mostly the same. */
    fun change(now: String): String {
        val text = now.replace(MARK, "")
        if (!now.startsWith(MARK)) {
            if (now.contains(MARK)) write(MARK + text)   // typed in front of the mark
            else {
                // Backspace took the mark, or everything was replaced
                hands.write(maxOf(1, typed.letters() - 1), text)
                typed = MARK + text
            }
            return typed
        }
        val end = now.indexOf('\n')
        if (end >= 0) {
            write(now.take(end))
            hands.press(listOf("enter"))
            val rest = now.drop(end + 1).replace(MARK, "")
            if (rest.isNotEmpty()) hands.write(0, rest)
            typed = MARK + rest
            return typed
        }
        val added = if (now.startsWith(typed)) now.drop(typed.length) else ""
        if (held.isNotEmpty() && added.length == 1 && added[0].lowercaseChar().let { it in 'a'..'z' || it in '0'..'9' }) {
            hands.press(held.toList() + added.lowercase())
            return typed
        }
        write(now)
        if (typed.length > LONGEST) typed = MARK
        return typed
    }

    /** What is in the field now has nothing to do with the computer any more. */
    fun restart(): String {
        typed = MARK
        return typed
    }

    private fun write(now: String) {
        var same = typed.commonPrefixWith(now).length
        // half of a smiley can't stay
        if (same > 0 && typed[same - 1].isHighSurrogate()) same--
        val erase = typed.drop(same).letters()
        val text = now.drop(same)
        if (erase > 0 || text.isNotEmpty()) hands.write(erase, text)
        typed = now
    }

    private fun String.letters() = codePointCount(0, length)
}
