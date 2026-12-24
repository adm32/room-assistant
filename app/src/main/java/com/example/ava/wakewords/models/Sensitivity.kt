package com.example.ava.wakewords.models

import kotlinx.serialization.Serializable

/** How easily a wake word is heard. The easier, the more often other speech is mistaken for it. */
@Serializable
enum class Sensitivity(private val easier: Float) {
    /** As strict as the wake word's maker chose. */
    NORMAL(0f),

    /** Also hears someone who faces away from the phone. */
    HIGH(0.13f),
    HIGHEST(0.23f);

    fun applyTo(wakeWord: WakeWordWithId): WakeWordWithId {
        val micro = wakeWord.wakeWord.micro
        val cutoff = (micro.probability_cutoff - easier)
            .coerceAtLeast(minOf(MIN_CUTOFF, micro.probability_cutoff))
        return wakeWord.copy(
            wakeWord = wakeWord.wakeWord.copy(micro = micro.copy(probability_cutoff = cutoff))
        )
    }

    private companion object {
        const val MIN_CUTOFF = 0.5f
    }
}
