package com.example.ava.tv

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class TvMuterTest {
    /** Whether the TV has sound after someone talked to the assistant and asked for [keys]. */
    private fun hasSoundAfter(vararg keys: SamsungKey, enabled: Boolean = true): Boolean {
        var hasSound = true
        runTest {
            fun press(key: SamsungKey) {
                hasSound = if (key == SamsungKey.MUTE) !hasSound else hasSound || key == SamsungKey.VOLUME_UP
            }
            val muter = TvMuter(backgroundScope, { enabled }, ::press)
            repeat(2) { muter.setQuiet(true) }
            runCurrent()
            assertEquals(!enabled, hasSound)
            for (key in keys) {
                press(key)
                muter.onPressed(key)
            }
            repeat(2) { muter.setQuiet(false) }
            runCurrent()
        }
        return hasSound
    }

    @Test
    fun should_mute_only_while_someone_talks() = assertEquals(true, hasSoundAfter())

    @Test
    fun should_do_nothing_if_disabled() = assertEquals(true, hasSoundAfter(enabled = false))

    @Test
    fun should_leave_the_tv_like_someone_asked_for() {
        assertEquals(false, hasSoundAfter(SamsungKey.MUTE))
        assertEquals(true, hasSoundAfter(SamsungKey.VOLUME_UP, SamsungKey.VOLUME_UP))
        assertEquals(true, hasSoundAfter(SamsungKey.CHANNEL_UP))
    }
}
