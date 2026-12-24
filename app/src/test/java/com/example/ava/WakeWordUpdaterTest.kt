package com.example.ava

import com.example.ava.stubs.stubWakeWordWithId
import com.example.ava.updates.WakeWordUpdater
import com.example.ava.updates.sha256
import com.example.ava.wakewords.models.WakeWord
import com.example.ava.wakewords.models.WakeWordWithId
import com.example.ava.wakewords.providers.DownloadedWakeWordProvider
import com.example.ava.wakewords.providers.withNewer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals

class WakeWordUpdaterTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val downloaded by lazy { DownloadedWakeWordProvider(File(folder.root, "wakeWords")) }
    private val builtIn = listOf("gemini", "other").map { id ->
        stubWakeWordWithId(id).let { it.copy(wakeWord = it.wakeWord.copy(version = 2)) }
    }
    private val online = mutableMapOf<String, ByteArray>()

    private suspend fun current() = builtIn.withNewer(downloaded.get())

    private fun publish(version: Int, model: String, sha256: String = model.toByteArray().sha256()) {
        online["gemini.json"] = """{"type": "micro", "wake_word": "Gemini", "model": "gemini.tflite",
            "version": $version, "sha256": "$sha256", "something_new": true,
            "micro": {"probability_cutoff": 0.9, "sliding_window_size": 5}}""".toByteArray()
        online["gemini.tflite"] = model.toByteArray()
    }

    private fun update(works: Boolean = true): Int = runBlocking {
        val updater = WakeWordUpdater(
            downloaded = downloaded,
            wakeWords = { current() },
            fetch = { online[it] },
            check = { _, _ -> check(works) }
        )
        updater.update()
        updater.updates.value
    }

    private fun model(id: String = "gemini") = runBlocking {
        val buffer = current().first { it.id == id }.load()
        ByteArray(buffer.remaining()).also { buffer.get(it) }.decodeToString()
    }

    @Test
    fun should_use_a_newer_version() = runBlocking {
        publish(version = 3, model = "better")
        assertEquals(1, update())
        assertEquals("better", model())
        assertEquals("", model("other"))
        assertEquals(listOf(3, 2), current().map { it.wakeWord.version })

        // Nothing new
        assertEquals(0, update())

        publish(version = 4, model = "best")
        assertEquals(1, update())
        assertEquals("best", model())
        assertEquals(listOf("gemini-4.tflite", "gemini.json"), File(folder.root, "wakeWords").list()!!.sorted())
    }

    @Test
    fun should_keep_the_current_one_if_something_is_wrong() {
        assertEquals(0, update()) // Offline
        publish(version = 2, model = "same version")
        assertEquals(0, update())
        publish(version = 3, model = "damaged", sha256 = "0")
        assertEquals(0, update())
        publish(version = 3, model = "unusable")
        assertEquals(0, update(works = false))
        online["gemini.json"] = "<html>".toByteArray()
        assertEquals(0, update())
        assertEquals("", model())
    }

    @Test
    fun should_use_the_one_of_a_newer_app() = runBlocking {
        publish(version = 3, model = "better")
        update()
        val newApp: List<WakeWordWithId> = builtIn.map { it.copy(wakeWord = it.wakeWord.copy(version = 5)) }
        assertEquals(listOf(5, 5), newApp.withNewer(downloaded.get()).map { it.wakeWord.version })
    }

    /** Phones with an older version of the app download these files from the main branch. */
    @Test
    fun should_have_the_right_checksum_for_our_wake_word() {
        val assets = File("src/main/assets/wakeWords")
        val wakeWord = Json.decodeFromString(WakeWord.serializer(), File(assets, "gemini.json").readText())
        assertEquals(File(assets, wakeWord.model).readBytes().sha256(), wakeWord.sha256)
    }
}
