package com.example.ava.hub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.io.File
import java.util.Base64

private const val WALLPAPER = "wallpaper"
private const val COVER = "cover"

/** A picture that the computer sent, [name] changes with it. */
class HubPicture(val name: String, val data: ByteArray)

/**
 * What the computer sent. It only sends what has changed, and everything is kept in [folder] for the
 * times when it is off.
 */
class HubStore(private val folder: File) {
    private val stateFile = File(folder, "state.json")
    private var known = JsonObject(emptyMap())
    private var isSaved = true
    private val _state = MutableStateFlow(HubState())
    val state = _state.asStateFlow()
    private val _wallpaper = MutableStateFlow<HubPicture?>(null)
    val wallpaper = _wallpaper.asStateFlow()
    private val _cover = MutableStateFlow<HubPicture?>(null)
    val cover = _cover.asStateFlow()

    /** Until then nobody knows whether there is a wallpaper. */
    val isLoaded = CompletableDeferred<Unit>()

    /** Reads what was kept. */
    @Synchronized
    fun load() {
        runCatching {
            if (stateFile.exists()) take(hubJson.parseToJsonElement(stateFile.readText()).jsonObject)
            folder.listFiles()?.find { it.name.startsWith("$WALLPAPER-") }?.let {
                _wallpaper.value = HubPicture(it.nameWithoutExtension.removePrefix("$WALLPAPER-"), it.readBytes())
            }
        }.onFailure { Timber.w(it, "Can't read what the home screen showed") }
        isSaved = true
        isLoaded.complete(Unit)
    }

    @Synchronized
    fun receive(message: JsonObject) {
        message[WALLPAPER]?.toPicture()?.let { picture ->
            _wallpaper.value = picture
            runCatching { keepWallpaper(picture) }.onFailure { Timber.w(it, "Can't keep the wallpaper") }
        }
        message[COVER]?.toPicture()?.let { _cover.value = it }
        take(JsonObject(message - WALLPAPER - COVER))
    }

    /** Writes it down if something has changed. */
    @Synchronized
    fun save() {
        if (isSaved) return
        runCatching {
            folder.mkdirs()
            val file = File(folder, "new.json")
            file.writeText(known.toString())
            file.renameTo(stateFile)
            isSaved = true
        }.onFailure { Timber.w(it, "Can't keep what the home screen shows") }
    }

    private fun take(news: JsonObject) {
        if (news.isEmpty()) return
        val all = JsonObject(known + news)
        runCatching { hubJson.decodeFromJsonElement<HubState>(all) }
            .onSuccess {
                known = all
                isSaved = false
                _state.value = it
            }
            .onFailure { Timber.w(it, "Can't read what the computer sent") }
    }

    private fun keepWallpaper(picture: HubPicture) {
        folder.mkdirs()
        val file = File(folder, "$WALLPAPER-${picture.name}.jpg")
        file.writeBytes(picture.data)
        folder.listFiles()?.filter { it.name.startsWith("$WALLPAPER-") && it != file }?.forEach { it.delete() }
    }
}

private fun JsonElement.toPicture(): HubPicture? {
    fun text(name: String) = ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull
    // the name becomes part of a file's name
    val name = text("name")?.takeIf { it.matches(Regex("[0-9a-zA-Z]{1,64}")) } ?: return null
    val data = runCatching { Base64.getDecoder().decode(text("data")) }.getOrNull() ?: return null
    return HubPicture(name, data)
}
