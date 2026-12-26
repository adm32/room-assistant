package com.example.ava.services

import android.content.Context
import android.media.AudioManager
import androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC
import androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH
import androidx.media3.common.C.USAGE_ASSISTANT
import androidx.media3.common.C.USAGE_MEDIA
import com.example.ava.BuildConfig
import com.example.ava.diagnostics.LastProblem
import com.example.ava.esphome.EspHomeDevice
import com.example.ava.esphome.android.logger.TimberLogger
import com.example.ava.esphome.android.mediaplayer.media3MediaPlayer
import com.example.ava.esphome.android.microphone.audioRecordMicrophoneFlow
import com.example.ava.esphome.android.wakeword.MicroWakeWord
import com.example.ava.esphome.entities.ButtonEntity
import com.example.ava.esphome.entities.Entity
import com.example.ava.esphome.entities.LightEntity
import com.example.ava.esphome.entities.MediaPlayerEntity
import com.example.ava.esphome.entities.SelectEntity
import com.example.ava.esphome.entities.SensorEntity
import com.example.ava.esphome.entities.SwitchEntity
import com.example.ava.esphome.entities.TextSensorEntity
import com.example.ava.esphome.entities.UpdateEntity
import com.example.ava.esphome.entities.UpdateEntityState
import com.example.ava.esphome.voiceassistant.VoiceAssistant
import com.example.ava.esphome.voiceassistant.VoiceInputImpl
import com.example.ava.esphome.voiceassistant.VoiceOutputImpl
import com.example.ava.esphome.wakeword.WakeWord
import com.example.ava.leds.BluetoothLedLink
import com.example.ava.leds.LedStrip
import com.example.ava.leds.ScreenColors
import com.example.ava.server.ServerImpl
import com.example.ava.settings.AudioProcessingSettingsStore
import com.example.ava.settings.LedSettingsStore
import com.example.ava.settings.LedStripSettings
import com.example.ava.settings.MicrophoneSettingsStore
import com.example.ava.settings.PlayerSettingsStore
import com.example.ava.settings.VoiceSatelliteSettingsStore
import com.example.ava.settings.availableStopWords
import com.example.ava.settings.availableWakeWords
import com.example.ava.tv.InfraredSender
import com.example.ava.tv.SamsungKey
import com.example.ava.tv.TvMuter
import com.example.ava.ui.screens.settings.audioSources
import com.example.ava.updates.UpdateStatus
import com.example.ava.updates.Updates
import com.example.ava.wakewords.models.Sensitivity
import com.example.esphomeproto.api.VoiceAssistantFeature
import com.example.esphomeproto.api.deviceInfoResponse
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext

class DeviceBuilder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val satelliteSettingsStore: VoiceSatelliteSettingsStore,
    private val microphoneSettingsStore: MicrophoneSettingsStore,
    private val audioProcessingSettingsStore: AudioProcessingSettingsStore,
    private val playerSettingsStore: PlayerSettingsStore,
    private val ledSettingsStore: LedSettingsStore,
    private val updates: Updates,
    private val lastProblem: LastProblem
) {
    suspend fun buildVoiceSatellite(coroutineContext: CoroutineContext): EspHomeDevice {
        val satelliteSettings = satelliteSettingsStore.get()
        // Need a reference to voiceOutput as it needs to be passed to
        // both the VoiceAssistant and MediaPlayerEntity
        val infrared = InfraredSender.find(context)
        val tvMuter = infrared?.let { sender ->
            TvMuter(
                scope = CoroutineScope(coroutineContext),
                isEnabled = { playerSettingsStore.muteTv.get() },
                press = { sender.press(it) }
            )
        }
        val voiceOutput = playerSettingsStore.toVoiceOutput(duckingChanged = { tvMuter?.setQuiet(it) })
        val wakeWord = MicroWakeWord()
        return EspHomeDevice(
            coroutineContext = coroutineContext,
            port = satelliteSettings.serverPort,
            server = ServerImpl(),
            deviceInfo = deviceInfoResponse {
                name = satelliteSettings.name
                macAddress = satelliteSettings.macAddress
                voiceAssistantFeatureFlags = VoiceAssistantFeature.VOICE_ASSISTANT.flag or
                        VoiceAssistantFeature.API_AUDIO.flag or
                        VoiceAssistantFeature.TIMERS.flag or
                        VoiceAssistantFeature.ANNOUNCE.flag or
                        VoiceAssistantFeature.START_CONVERSATION.flag
            },
            voiceAssistant = VoiceAssistant(
                coroutineContext = coroutineContext,
                voiceInput = microphoneSettingsStore.toVoiceInput(wakeWord),
                voiceOutput = voiceOutput,
                quietAfterCommands = { playerSettingsStore.quietAfterCommands.get() },
                onWakeWordsOffered = { updates.fromHome.update(it) }
            ),
            logger = TimberLogger(),
            entities = listOf(
                MediaPlayerEntity(
                    key = 0,
                    name = "Media Player",
                    objectId = "media_player",
                    mediaPlayer = voiceOutput,
                    getVolumeState = playerSettingsStore.volume,
                    setVolume = { playerSettingsStore.volume.set(it) },
                    getMutedState = playerSettingsStore.muted,
                    setMuted = { playerSettingsStore.muted.set(it) }
                ),
                SwitchEntity(
                    key = 1,
                    name = "Mute Microphone",
                    objectId = "mute_microphone",
                    getState = microphoneSettingsStore.muted
                ) { microphoneSettingsStore.muted.set(it) },
                SwitchEntity(
                    key = 2,
                    name = "Enable Wake Sound",
                    objectId = "enable_wake_sound",
                    getState = playerSettingsStore.enableWakeSound
                ) { playerSettingsStore.enableWakeSound.set(it) },
                SwitchEntity(
                    key = 3,
                    name = "Repeat Timer Sound",
                    objectId = "repeat_timer_sound",
                    getState = playerSettingsStore.repeatTimerFinishedSound
                ) { playerSettingsStore.repeatTimerFinishedSound.set(it) }
            ) + ledSettingsStore.get().strips.toLightEntities(coroutineContext, satelliteSettings.serverPort + 1) +
                    tvEntities(infrared, tvMuter) + tuningEntities(wakeWord)
        )
    }

    /** Lets Home Assistant change how the phone listens, so that nobody has to go to it for that. */
    private fun tuningEntities(wakeWord: WakeWord): List<Entity> = listOf(
        SelectEntity(
            key = 2000,
            name = "Wake Word Sensitivity",
            objectId = "wake_word_sensitivity",
            icon = "mdi:ear-hearing",
            options = mapOf(
                Sensitivity.NORMAL to "Normal",
                Sensitivity.HIGH to "High",
                Sensitivity.HIGHEST to "Very high"
            ),
            getState = microphoneSettingsStore.sensitivity,
            setState = { microphoneSettingsStore.sensitivity.set(it) }
        ),
        SelectEntity(
            key = 2001,
            name = "Microphone Mode",
            objectId = "microphone_mode",
            icon = "mdi:microphone-settings",
            options = audioSources.associate { it.key to it.value },
            getState = audioProcessingSettingsStore.audioSource,
            setState = { audioProcessingSettingsStore.audioSource.set(it) }
        ),
        SwitchEntity(
            key = 2002,
            name = "Quiet After Commands",
            objectId = "quiet_after_commands",
            getState = playerSettingsStore.quietAfterCommands
        ) { playerSettingsStore.quietAfterCommands.set(it) },
        SensorEntity(
            key = 2003,
            name = "Wake Word Score",
            objectId = "wake_word_score",
            icon = "mdi:account-voice",
            unit = "%",
            getState = wakeWord.lastScore.map { it * 100 }
        ),
        TextSensorEntity(
            key = 2006,
            name = "Last Problem",
            objectId = "last_problem",
            icon = "mdi:alert-circle-outline",
            getState = lastProblem.text
        ),
        UpdateEntity(
            key = 2004,
            name = "App",
            objectId = "app",
            releaseUrl = "https://github.com/adm32/room-assistant/releases/latest",
            getState = updates.app.state.map {
                UpdateEntityState(
                    currentVersion = BuildConfig.VERSION_NAME,
                    latestVersion = it.release?.versionName ?: BuildConfig.VERSION_NAME,
                    isInstalling = it.status == UpdateStatus.INSTALLING
                )
            },
            // Not awaited, other messages have to be handled in the meantime
            onCheck = { updates.checkNow() },
            onInstall = { updates.installNow() }
        )
    )

    /**
     * The lights for the LED strips that are supported. They can also show the colours of a computer's
     * screen, which arrive at [screenPort].
     */
    private fun List<LedStripSettings>.toLightEntities(
        coroutineContext: CoroutineContext,
        screenPort: Int
    ): List<LightEntity> {
        val strips = mapNotNull { settings ->
            settings.model?.let { settings to LedStrip(coroutineContext, it, BluetoothLedLink(context, settings.address, it)) }
        }
        if (strips.isEmpty()) return emptyList()
        val screenColors = ScreenColors(coroutineContext, screenPort, strips.map { it.second })
        return strips.map { (settings, strip) ->
            val number = settings.number
            LightEntity(
                key = 3 + number, // After the entities above
                name = if (number == 1) "LED Strip" else "LED Strip $number",
                objectId = if (number == 1) "led_strip" else "led_strip_$number",
                state = strip.state,
                setState = { strip.set(it) },
                onClose = {
                    screenColors.close()
                    strip.close()
                }
            )
        }
    }

    /** The keys of a Samsung TV remote, if the phone has an infrared sender. */
    private fun tvEntities(sender: InfraredSender?, muter: TvMuter?): List<Entity> {
        if (sender == null) return emptyList()
        return listOf(
            SwitchEntity(
                key = 2005,
                name = "Mute TV While Listening",
                objectId = "mute_tv_while_listening",
                getState = playerSettingsStore.muteTv
            ) { playerSettingsStore.muteTv.set(it) }
        ) + SamsungKey.entries.map {
            ButtonEntity(
                key = 1000 + it.ordinal, // Leaves room for LED strips
                name = it.title,
                objectId = it.title.lowercase().replace(' ', '_'),
                icon = it.icon,
                onPress = {
                    sender.press(it)
                    muter?.onPressed(it)
                }
            )
        }
    }

    private fun MicrophoneSettingsStore.toVoiceInput(wakeWord: WakeWord) = VoiceInputImpl(
        microphone = audioProcessingSettingsStore.toMicrophone(),
        wakeWord = wakeWord,
        availableWakeWords = { get().availableWakeWords(context) },
        availableStopWords = { get().availableStopWords(context) },
        activeWakeWords = activeWakeWords,
        activeStopWords = activeStopWords,
        muted = muted,
        sensitivity = sensitivity,
        playsWakeSound = { playerSettingsStore.enableWakeSound.get() },
        wakeWordUpdates = updates.wakeWordUpdates
    )

    private fun AudioProcessingSettingsStore.toMicrophone() = audioRecordMicrophoneFlow(
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager,
        audioSource = audioSource,
        audioMode = audioMode,
        useSpeakerphone = speakerphone
    )

    private suspend fun PlayerSettingsStore.toVoiceOutput(
        duckingChanged: (Boolean) -> Unit
    ): VoiceOutputImpl {
        val playerSettings = get()
        return VoiceOutputImpl(
            ttsPlayer = context.media3MediaPlayer(
                USAGE_ASSISTANT,
                AUDIO_CONTENT_TYPE_SPEECH,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK

            ),
            mediaPlayer = context.media3MediaPlayer(
                USAGE_MEDIA,
                AUDIO_CONTENT_TYPE_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ),
            enableWakeSound = { enableWakeSound.get() },
            wakeSound = { wakeSound.get() },
            timerFinishedSound = { timerFinishedSound.get() },
            repeatTimerFinishedSound = { repeatTimerFinishedSound.get() },
            enableErrorSound = { enableErrorSound.get() },
            errorSound = { errorSound.get() },
            volume = playerSettings.volume,
            muted = playerSettings.muted,
            duckingChanged = duckingChanged
        )
    }
}