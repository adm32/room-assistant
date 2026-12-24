package com.example.ava.esphome.android.wakeword

import com.example.ava.esphome.wakeword.WakeWord
import com.example.ava.wakewords.microwakeword.MicroWakeWordDetector
import com.example.ava.wakewords.microwakeword.MicroWakeWordModel
import com.example.ava.wakewords.models.WakeWordWithId
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import timber.log.Timber
import java.nio.ByteBuffer

class MicroWakeWord() : WakeWord {
    private var detector: MicroWakeWordDetector? = null

    override suspend fun setWakeWords(wakeWords: List<WakeWordWithId>) {
        clearWakeWords()
        Timber.d("Setting wake words ${wakeWords.map { it.id }}")
        detector = MicroWakeWordDetector(wakeWords.mapNotNull { it.toMicroWakeWordOrNull() })
    }

    override fun clearWakeWords() {
        detector?.let {
            it.close()
            detector = null
            Timber.d("Cleared wake words")
        }
    }

    private val _lastScore = MutableSharedFlow<Float>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val lastScore = _lastScore.asSharedFlow()

    override fun detect(audio: ByteBuffer) = detector?.let { detector ->
        val detected = detector.detect(audio).map { it.id }.toList()
        detector.takeScore()?.let { _lastScore.tryEmit(it) }
        detected
    } ?: emptyList()

    override fun close() {
        clearWakeWords()
    }

    private suspend fun WakeWordWithId.toMicroWakeWordOrNull() = runCatching {
        MicroWakeWordModel(
            id = id,
            model = load(),
            probabilityCutoff = wakeWord.micro.probability_cutoff,
            slidingWindowSize = wakeWord.micro.sliding_window_size
        )
    }.onFailure {
        Timber.e(it, "Error loading wake word: $id")
    }.getOrNull()
}