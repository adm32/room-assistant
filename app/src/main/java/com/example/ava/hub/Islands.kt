package com.example.ava.hub

import com.example.ava.esphome.voiceassistant.VoiceTimer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Duration.Companion.minutes

private val PAUSED_STAYS = 1.minutes

internal fun VoiceTimer.forIsland() = when (this) {
    is VoiceTimer.Ringing -> IslandTimer(name, totalDuration.inWholeMilliseconds)
    is VoiceTimer.Running -> IslandTimer(name, totalDuration.inWholeMilliseconds, endsAt = endsAt.toEpochMilliseconds())
    is VoiceTimer.Paused -> IslandTimer(name, totalDuration.inWholeMilliseconds, left = remainingDuration.inWholeMilliseconds)
}

/** There is one island: what plays counts more than what doesn't, and then this phone more than the computer. */
internal fun songOf(phone: HubMedia?, computer: HubMedia?) = listOfNotNull(phone, computer)
    .filter { it.title.isNotEmpty() }.run { firstOrNull { it.isPlaying } ?: firstOrNull() }

/** A song while it plays, and for a while after it was paused, so that it can go on with a tap. */
internal fun Flow<HubMedia?>.whilePlayed(): Flow<HubMedia?> {
    var wasPlaying = false
    return transformLatest { media ->
        when {
            media == null || media.title.isEmpty() -> wasPlaying = false
            media.isPlaying -> {
                wasPlaying = true
                return@transformLatest emit(media)
            }

            wasPlaying -> {
                emit(media)
                delay(PAUSED_STAYS)
                wasPlaying = false
            }
        }
        emit(null)
    }
}
