package com.example.ava.updates

import com.example.ava.wakewords.models.WakeWord
import com.example.ava.wakewords.models.WakeWordWithId
import com.example.ava.wakewords.providers.DownloadedWakeWordProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber

private val json = Json { ignoreUnknownKeys = true }

/**
 * Downloads better versions of wake words, so that they don't need a new version of the app.
 * @param wakeWords The current wake words that can be updated.
 * @param fetch Returns a file from the folder with the newest wake words, null if there is none.
 * @param check Throws if a wake word doesn't work.
 */
class WakeWordUpdater(
    private val downloaded: DownloadedWakeWordProvider,
    private val wakeWords: suspend () -> List<WakeWordWithId>,
    private val fetch: (name: String) -> ByteArray?,
    private val check: (WakeWord, model: ByteArray) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _updates = MutableStateFlow(0)

    /** How often wake words were updated since the app started. */
    val updates = _updates.asStateFlow()

    suspend fun update() = withContext(dispatcher) {
        for (current in wakeWords()) runCatching {
            val text = fetch("${current.id}.json")?.decodeToString() ?: return@runCatching
            val latest = json.decodeFromString(WakeWord.serializer(), text)
            if (latest.version <= current.wakeWord.version) return@runCatching
            val model = fetch(latest.model) ?: error("The model is missing")
            check(model.sha256() == latest.sha256) { "The model is damaged" }
            check(latest, model)
            downloaded.save(current.id, latest, model)
            Timber.i("Updated wake word ${current.id} to version ${latest.version}")
            _updates.update { it + 1 }
        }.onFailure { Timber.w(it, "Couldn't update wake word: ${current.id}") }
    }
}
