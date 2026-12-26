package com.example.ava

import com.example.ava.stubs.stubWakeWordWithId
import com.example.ava.updates.HomeWakeWords
import com.example.ava.updates.sha256
import com.example.ava.wakewords.providers.DownloadedWakeWordProvider
import com.example.ava.wakewords.providers.withHome
import com.example.esphomeproto.api.VoiceAssistantExternalWakeWord
import com.example.esphomeproto.api.voiceAssistantExternalWakeWord
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals

private const val FOLDER = "http://homeassistant.local:8123/api/esphome/wake_words"

class HomeWakeWordsTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val directory by lazy { File(folder.root, "home") }
    private val saved by lazy { DownloadedWakeWordProvider(directory) }
    private val builtIn = listOf("gemini", "other").map { stubWakeWordWithId(it) }
    private val files = mutableMapOf<String, ByteArray>()
    private val fetched = mutableListOf<String>()

    /** Puts a wake word into Home Assistant's folder, returns what Home Assistant says about it. */
    private fun put(id: String, model: String, cutoff: Float = 0.9f, hash: String? = null, type: String = "micro"): VoiceAssistantExternalWakeWord {
        files["$FOLDER/$id.json"] = """{"type": "$type", "wake_word": "Gemini", "model": "$id.tflite",
            "micro": {"probability_cutoff": $cutoff, "sliding_window_size": 5}}""".toByteArray()
        files["$FOLDER/$id.tflite"] = model.toByteArray()
        return voiceAssistantExternalWakeWord {
            this.id = id
            wakeWord = "Gemini"
            modelType = type
            modelSize = model.length
            modelHash = hash ?: model.toByteArray().sha256()
            url = "$FOLDER/$id.json"
        }
    }

    /** Returns how many wake words changed. */
    private fun update(vararg offered: VoiceAssistantExternalWakeWord, works: Boolean = true): Int = runBlocking {
        fetched.clear()
        val home = HomeWakeWords(
            saved = saved,
            fetch = { fetched += it.substringAfterLast('/'); files[it] },
            check = { _, _ -> check(works) }
        )
        home.update(offered.toList())
        home.updates.value
    }

    private fun current() = runBlocking {
        builtIn.withHome(saved.get()).associate { wakeWord ->
            val buffer = wakeWord.load()
            wakeWord.id to ByteArray(buffer.remaining()).also { buffer.get(it) }.decodeToString()
        }
    }

    @Test
    fun should_replace_the_wake_word_with_the_same_name() {
        val offered = put("gemini", "mine")
        assertEquals(1, update(offered))
        assertEquals(mapOf("gemini" to "mine", "other" to ""), current())

        // The next connection doesn't download the model again
        assertEquals(0, update(offered))
        assertEquals(listOf("gemini.json"), fetched)

        assertEquals(1, update(put("gemini", "mine, better")))
        assertEquals(mapOf("gemini" to "mine, better", "other" to ""), current())
        assertEquals(2, directory.list()!!.size)
    }

    @Test
    fun should_notice_other_settings_for_the_same_model() {
        assertEquals(1, update(put("gemini", "mine")))
        assertEquals(1, update(put("gemini", "mine", cutoff = 0.7f)))
        assertEquals(0.7f, runBlocking { saved.get() }.single().wakeWord.micro.probability_cutoff)
        assertEquals("mine", current()["gemini"])
    }

    @Test
    fun should_add_new_ones_and_forget_removed_ones() {
        assertEquals(2, update(put("gemini", "mine"), put("jarvis-2", "new")))
        assertEquals(mapOf("gemini" to "mine", "other" to "", "jarvis-2" to "new"), current())
        assertEquals(1, update(put("jarvis-2", "new")))
        assertEquals(mapOf("gemini" to "", "other" to "", "jarvis-2" to "new"), current())
        assertEquals(1, update())
        assertEquals(mapOf("gemini" to "", "other" to ""), current())
        assertEquals(emptyList(), directory.list()!!.toList())
    }

    @Test
    fun should_keep_the_current_one_if_something_is_wrong() {
        assertEquals(1, update(put("gemini", "mine")))
        assertEquals(0, update(put("gemini", "damaged", hash = "0")))
        assertEquals(0, update(put("gemini", "unusable"), works = false))
        val missing = put("gemini", "missing")
        files.remove("$FOLDER/gemini.tflite")
        assertEquals(0, update(missing))
        files.clear()
        assertEquals(0, update(missing))
        assertEquals("mine", current()["gemini"])
    }

    @Test
    fun should_ignore_what_it_cant_use() {
        val outside = put("gemini", "mine").toBuilder().setId("../settings").build()
        assertEquals(0, update(outside, put("gemini", "for something else", type = "openWakeWord")))
        assertEquals(emptyList(), fetched)
        assertEquals(mapOf("gemini" to "", "other" to ""), current())
    }
}
