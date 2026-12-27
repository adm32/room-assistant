package com.example.ava.settings

import android.content.Context
import androidx.datastore.dataStoreFile
import com.example.ava.leds.LedModel
import com.example.ava.leds.LedState
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.Serializable
import javax.inject.Singleton

private const val SETTINGS_FILE_NAME = "led_settings.json"

/**
 * A Bluetooth LED strip to control. [number] starts at 1 and tells the strips apart in Home
 * Assistant, so it stays the same when other strips are removed. [modelId] is set if the strip
 * needs other commands than its name suggests. [lastState] is what it goes back to when the app starts.
 */
@Serializable
data class LedStripSettings(
    val number: Int,
    val deviceName: String,
    val address: String,
    val modelId: String? = null,
    val lastState: LedState = LedState(),
) {
    /** Null if the strip isn't supported. */
    val model get() = modelId?.let { LedModel.forId(it) } ?: LedModel.forName(deviceName)
}

/** The Bluetooth LED strips to control. */
@Serializable
data class LedSettings(
    val strips: List<LedStripSettings> = emptyList()
) {
    /** Adds a strip with the first free number, or returns the same settings if it's known. */
    fun plus(deviceName: String, address: String): LedSettings {
        if (strips.any { it.address == address }) return this
        val number = generateSequence(1) { it + 1 }.first { n -> strips.none { it.number == n } }
        return LedSettings((strips + LedStripSettings(number, deviceName, address)).sortedBy { it.number })
    }

    fun withModel(address: String, model: LedModel) = change(address) { copy(modelId = model.id) }

    fun withState(address: String, state: LedState) = change(address) { copy(lastState = state) }

    private fun change(address: String, newSettings: LedStripSettings.() -> LedStripSettings) =
        LedSettings(strips.map { if (it.address == address) it.newSettings() else it })

    fun minus(address: String) = LedSettings(strips.filter { it.address != address })
}

private val DEFAULT = LedSettings()

/**
 * Used to inject a concrete implementation of LedSettingsStore
 */
@Suppress("unused")
@Module
@InstallIn(SingletonComponent::class)
object LedSettingsModule {
    @Provides
    @Singleton
    fun provideLedSettingsStore(@ApplicationContext context: Context): LedSettingsStore =
        object : LedSettingsStore, SettingsStore<LedSettings> by SettingsStoreImpl(
            default = DEFAULT,
            produceFile = { context.dataStoreFile(SETTINGS_FILE_NAME) },
            serializer = LedSettings.serializer()
        ) {}
}

interface LedSettingsStore : SettingsStore<LedSettings>
