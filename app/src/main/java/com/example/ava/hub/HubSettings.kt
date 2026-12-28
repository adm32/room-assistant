package com.example.ava.hub

import android.content.Context
import androidx.datastore.dataStoreFile
import com.example.ava.settings.SettingState
import com.example.ava.settings.SettingsStore
import com.example.ava.settings.SettingsStoreImpl
import com.example.ava.settings.setting
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.Serializable
import javax.inject.Singleton

@Serializable
data class HubSettings(
    /** What is on the home screen, null for what the computer suggests. */
    val apps: List<String>? = null,
    val staysOn: Boolean = true,
    val isDarkAtNight: Boolean = false,
    val turnsPages: Boolean = true,
    /** Whether the home screen stays as thin lines when the screen is turned off. */
    val isAlwaysOn: Boolean = true,
    /** Whether songs, timers and the charger show up around the camera. */
    val showsIsland: Boolean = true,
    /** Whether the assistant is also shown on top of other apps. */
    val showsAssistant: Boolean = true,
    /** The name of the picture that Android has as its wallpaper. */
    val systemWallpaper: String = "",
    val mouse: MouseOptions = MouseOptions()
)

@Suppress("unused")
@Module
@InstallIn(SingletonComponent::class)
object HubSettingsModule {
    @Provides
    @Singleton
    fun provideHubSettingsStore(@ApplicationContext context: Context): HubSettingsStore =
        object : HubSettingsStore, SettingsStore<HubSettings> by SettingsStoreImpl(
            default = HubSettings(),
            produceFile = { context.dataStoreFile("hub_settings.json") },
            serializer = HubSettings.serializer()
        ) {}
}

interface HubSettingsStore : SettingsStore<HubSettings> {
    val apps: SettingState<List<String>?>
        get() = setting(get = { apps }, set = { copy(apps = it) })
    val staysOn: SettingState<Boolean>
        get() = setting(get = { staysOn }, set = { copy(staysOn = it) })
    val isDarkAtNight: SettingState<Boolean>
        get() = setting(get = { isDarkAtNight }, set = { copy(isDarkAtNight = it) })
    val turnsPages: SettingState<Boolean>
        get() = setting(get = { turnsPages }, set = { copy(turnsPages = it) })
    val isAlwaysOn: SettingState<Boolean>
        get() = setting(get = { isAlwaysOn }, set = { copy(isAlwaysOn = it) })
    val showsIsland: SettingState<Boolean>
        get() = setting(get = { showsIsland }, set = { copy(showsIsland = it) })
    val showsAssistant: SettingState<Boolean>
        get() = setting(get = { showsAssistant }, set = { copy(showsAssistant = it) })
    val systemWallpaper: SettingState<String>
        get() = setting(get = { systemWallpaper }, set = { copy(systemWallpaper = it) })
    val mouse: SettingState<MouseOptions>
        get() = setting(get = { mouse }, set = { copy(mouse = it) })
}
