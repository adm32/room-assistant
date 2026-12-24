package com.example.ava.tv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Mutes the TV while someone talks to the assistant, because speech from the TV makes it hard to
 * understand them. Remotes can only switch between muted and not muted, so this has to remember
 * what it did.
 */
class TvMuter(
    scope: CoroutineScope,
    private val isEnabled: suspend () -> Boolean,
    private val press: suspend (SamsungKey) -> Unit
) {
    private val requests = Channel<Boolean>(Channel.UNLIMITED)
    private var isMuted = false

    init {
        scope.launch {
            for (quiet in requests) {
                if (quiet == isMuted || (quiet && !isEnabled())) continue
                isMuted = quiet
                press(SamsungKey.MUTE)
            }
        }
    }

    fun setQuiet(quiet: Boolean) {
        requests.trySend(quiet)
    }

    /** Call when another key was pressed. */
    fun onPressed(key: SamsungKey) {
        // These turn the sound on by themselves, or the TV off
        if (key != SamsungKey.MUTE && key != SamsungKey.SOURCE &&
            key != SamsungKey.CHANNEL_UP && key != SamsungKey.CHANNEL_DOWN
        ) isMuted = false
    }
}
