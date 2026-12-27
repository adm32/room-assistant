package com.example.ava

import com.example.ava.esphome.voiceassistant.VoiceInputImpl
import com.example.ava.stubs.StubMicrophone
import com.example.ava.stubs.StubWakeWord
import com.example.ava.stubs.stubSettingState
import com.example.ava.stubs.stubWakeWordWithId
import com.example.ava.wakewords.models.Sensitivity
import com.example.ava.wakewords.models.WakeWordWithId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

class SensitivityTest {
    private fun word(id: String, cutoff: Float) = stubWakeWordWithId(id).let {
        it.copy(wakeWord = it.wakeWord.copy(micro = it.wakeWord.micro.copy(probability_cutoff = cutoff)))
    }

    private val WakeWordWithId.cutoff get() = wakeWord.micro.probability_cutoff

    @Test
    fun should_make_wake_words_easier_to_hear() {
        assertEquals(0.97f, Sensitivity.LOW.applyTo(word("gemini", 0.93f)).cutoff, 0.001f)
        assertEquals(0.98f, Sensitivity.LOW.applyTo(word("strict", 0.97f)).cutoff, 0.001f)
        assertEquals(0.99f, Sensitivity.LOW.applyTo(word("stricter", 0.99f)).cutoff, 0.001f)
        assertEquals(0.93f, Sensitivity.NORMAL.applyTo(word("gemini", 0.93f)).cutoff, 0.001f)
        assertEquals(0.8f, Sensitivity.HIGH.applyTo(word("gemini", 0.93f)).cutoff, 0.001f)
        assertEquals(0.7f, Sensitivity.HIGHEST.applyTo(word("gemini", 0.93f)).cutoff, 0.001f)
        assertEquals(0.5f, Sensitivity.HIGHEST.applyTo(word("hey_luna", 0.63f)).cutoff, 0.001f)
        assertEquals(0.4f, Sensitivity.HIGHEST.applyTo(word("other", 0.4f)).cutoff, 0.001f)
    }

    @Test
    fun should_only_change_wake_words() = runTest {
        var cutoffs = emptyMap<String, Float>()
        val detector = object : StubWakeWord() {
            override suspend fun setWakeWords(wakeWords: List<WakeWordWithId>) {
                super.setWakeWords(wakeWords)
                cutoffs = wakeWords.associate { it.id to it.cutoff }
            }
        }
        VoiceInputImpl(
            microphone = flowOf(StubMicrophone()),
            wakeWord = detector,
            availableWakeWords = { listOf(word("gemini", 0.93f)) },
            availableStopWords = { listOf(word("stop", 0.9f)) },
            activeWakeWords = stubSettingState(listOf("gemini")),
            activeStopWords = stubSettingState(listOf("stop")),
            muted = stubSettingState(false),
            sensitivity = flowOf(Sensitivity.HIGH)
        ).start().first()

        assertEquals(0.8f, cutoffs.getValue("gemini"), 0.001f)
        assertEquals(0.9f, cutoffs.getValue("stop"), 0.001f)
    }
}
