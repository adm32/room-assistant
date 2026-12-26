package com.example.ava.wakewords.providers

import com.example.ava.wakewords.models.WakeWord
import com.example.ava.wakewords.models.WakeWordWithId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

private val json = Json { ignoreUnknownKeys = true }

/** Wake words that were downloaded into [directory]. */
class DownloadedWakeWordProvider(
    private val directory: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : WakeWordProvider {
    override suspend fun get(): List<WakeWordWithId> = withContext(dispatcher) {
        directory.listFiles { it.extension == "json" }.orEmpty().mapNotNull { file ->
            runCatching {
                val wakeWord = json.decodeFromString(WakeWord.serializer(), file.readText())
                val model = File(directory, wakeWord.model)
                check(model.isFile) { "The model is missing" }
                WakeWordWithId(file.nameWithoutExtension, wakeWord) { load(model) }
            }.onFailure { Timber.e(it, "Error loading downloaded wake word: $file") }.getOrNull()
        }
    }

    /** Saves a wake word. The one that is in use stays complete until the new one is. */
    suspend fun save(
        id: String,
        wakeWord: WakeWord,
        model: ByteArray,
        fileName: String = "$id-${wakeWord.version}.tflite"
    ) = withContext(dispatcher) {
        directory.mkdirs()
        val modelFile = File(directory, fileName)
        // Never write to a file that may be in use
        if (!modelFile.isFile || !modelFile.readBytes().contentEquals(model)) modelFile.writeBytes(model)
        val newJson = File(directory, "$id.new")
        newJson.writeText(json.encodeToString(WakeWord.serializer(), wakeWord.copy(model = modelFile.name)))
        check(newJson.renameTo(File(directory, "$id.json"))) { "Can't save $id" }
        directory.listFiles { it.name.startsWith("$id-") && it.name != modelFile.name }
            ?.forEach { it.delete() }
    }

    suspend fun delete(id: String) = withContext(dispatcher) {
        File(directory, "$id.json").delete()
        directory.listFiles { it.name.startsWith("$id-") }?.forEach { it.delete() }
    }

    private suspend fun load(model: File): ByteBuffer = withContext(dispatcher) {
        model.inputStream().use { stream ->
            stream.channel.map(FileChannel.MapMode.READ_ONLY, 0, model.length())
                .apply { order(ByteOrder.nativeOrder()) }
        }
    }
}

/** Replaces wake words with their downloaded version if it is newer. */
fun List<WakeWordWithId>.withNewer(downloaded: List<WakeWordWithId>) = map { wakeWord ->
    downloaded.firstOrNull { it.id == wakeWord.id && it.wakeWord.version > wakeWord.wakeWord.version }
        ?: wakeWord
}

/** Adds the wake words from Home Assistant, which replace others with the same id. */
fun List<WakeWordWithId>.withHome(home: List<WakeWordWithId>) =
    map { wakeWord -> home.firstOrNull { it.id == wakeWord.id } ?: wakeWord } +
            home.filter { new -> none { it.id == new.id } }
