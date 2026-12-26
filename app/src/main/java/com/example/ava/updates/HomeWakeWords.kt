package com.example.ava.updates

import com.example.ava.wakewords.models.WakeWord
import com.example.ava.wakewords.providers.DownloadedWakeWordProvider
import com.example.esphomeproto.api.VoiceAssistantExternalWakeWord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import timber.log.Timber

private const val MAX_MODEL_SIZE = 5_000_000
private val VALID_ID = Regex("[A-Za-z0-9_-]{1,64}")

private val json = Json { ignoreUnknownKeys = true }

/**
 * Takes over the wake words from the folder custom_wake_words of Home Assistant, for example ones
 * that were tuned to someone's voice and shouldn't leave the home. One with the name of a wake word
 * of the app replaces it. They are used as long as Home Assistant offers them.
 * @param fetch Returns the file at a URL, null if there is none.
 * @param check Throws if a wake word doesn't work.
 */
class HomeWakeWords(
    private val saved: DownloadedWakeWordProvider,
    private val fetch: (url: String) -> ByteArray?,
    private val check: (WakeWord, model: ByteArray) -> Unit,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val mutex = Mutex()
    private val _updates = MutableStateFlow(0)

    /** How often they changed since the app started. */
    val updates = _updates.asStateFlow()

    /** Call this with everything that Home Assistant offers whenever it connects. */
    suspend fun update(offered: List<VoiceAssistantExternalWakeWord>) = withContext(dispatcher) {
        mutex.withLock {
            val usable = offered.filter { it.modelType == "micro" && VALID_ID.matches(it.id) }
            val current = saved.get().associate { it.id to it.wakeWord }
            for (id in current.keys - usable.map { it.id }.toSet()) {
                saved.delete(id)
                Timber.i("Home Assistant doesn't offer wake word $id any more")
                _updates.update { it + 1 }
            }
            for (wakeWord in usable) runCatching {
                if (take(wakeWord, current[wakeWord.id])) {
                    Timber.i("Took over wake word ${wakeWord.id} from Home Assistant")
                    _updates.update { it + 1 }
                }
            }.onFailure { Timber.w(it, "Can't take over wake word: ${wakeWord.id}") }
        }
    }

    /** Whether it is new or has changed. */
    private suspend fun take(offered: VoiceAssistantExternalWakeWord, current: WakeWord?): Boolean {
        val text = fetch(offered.url)?.decodeToString() ?: error("The settings are missing")
        val latest = json.decodeFromString(WakeWord.serializer(), text)
            .copy(sha256 = offered.modelHash.lowercase())
        if (latest.copy(model = "") == current?.copy(model = "")) return false
        check(offered.modelSize <= MAX_MODEL_SIZE) { "The model is too large" }
        // Home Assistant only offers models that are called like their settings
        val model = fetch("${offered.url.substringBeforeLast('/')}/${offered.id}.tflite")
            ?: error("The model is missing")
        check(model.sha256() == latest.sha256) { "The model is damaged" }
        check(latest, model)
        saved.save(offered.id, latest, model, fileName = "${offered.id}-${latest.sha256}.tflite")
        return true
    }
}
