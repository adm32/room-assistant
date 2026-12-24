package com.example.ava.esphome.wakeword

import com.example.ava.wakewords.models.WakeWordWithId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.nio.ByteBuffer

/**
 * Interface for detecting wake words in audio.
 */
interface WakeWord : AutoCloseable {
    /**
     * Sets the wake words to detect.
     */
    suspend fun setWakeWords(wakeWords: List<WakeWordWithId>)

    /**
     * Clears the wake words to detect.
     */
    fun clearWakeWords()

    /**
     * Detects wake words in the provided audio.
     * Returns a list of wake word ids that were detected.
     */
    fun detect(audio: ByteBuffer): List<String>

    /** How much the last sound that was like a wake word was like it, from 0 to 1. */
    val lastScore: Flow<Float> get() = emptyFlow()
}