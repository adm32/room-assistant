package com.example.ava.settings

import android.content.Context
import androidx.datastore.dataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.Serializable
import javax.inject.Singleton

private const val SETTINGS_FILE_NAME = "led_settings.json"

/** The Bluetooth LED strip to control, both are empty if there is none. */
@Serializable
data class LedSettings(
    val deviceName: String = "",
    val address: String = "",
)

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
