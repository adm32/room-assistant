package com.example.ava.services

import android.content.Context
import android.media.AudioManager
import androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC
import androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH
import androidx.media3.common.C.USAGE_ASSISTANT
import androidx.media3.common.C.USAGE_MEDIA
import com.example.ava.esphome.EspHomeDevice
import com.example.ava.esphome.android.logger.TimberLogger
import com.example.ava.esphome.android.mediaplayer.media3MediaPlayer
import com.example.ava.esphome.android.microphone.audioRecordMicrophoneFlow
import com.example.ava.esphome.android.wakeword.MicroWakeWord
import com.example.ava.esphome.entities.ButtonEntity
import com.example.ava.esphome.entities.LightEntity
import com.example.ava.esphome.entities.MediaPlayerEntity
import com.example.ava.esphome.entities.SwitchEntity
import com.example.ava.esphome.voiceassistant.VoiceAssistant
import com.example.ava.esphome.voiceassistant.VoiceInputImpl
import com.example.ava.esphome.voiceassistant.VoiceOutputImpl
import com.example.ava.leds.BluetoothLedLink
import com.example.ava.leds.LedStrip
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
import com.example.esphomeproto.api.VoiceAssistantFeature
import com.example.esphomeproto.api.deviceInfoResponse
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext

class DeviceBuilder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val satelliteSettingsStore: VoiceSatelliteSettingsStore,
    private val microphoneSettingsStore: MicrophoneSettingsStore,
    private val audioProcessingSettingsStore: AudioProcessingSettingsStore,
    private val playerSettingsStore: PlayerSettingsStore,
    private val ledSettingsStore: LedSettingsStore
) {
    suspend fun buildVoiceSatellite(coroutineContext: CoroutineContext): EspHomeDevice {
        val satelliteSettings = satelliteSettingsStore.get()
        // Need a reference to voiceOutput as it needs to be passed to
        // both the VoiceAssistant and MediaPlayerEntity
        val voiceOutput = playerSettingsStore.toVoiceOutput()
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
                voiceInput = microphoneSettingsStore.toVoiceInput(),
                voiceOutput = voiceOutput,
                quietAfterCommands = { playerSettingsStore.quietAfterCommands.get() }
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
            ) + ledSettingsStore.get().strips.mapNotNull { it.toLightEntity(coroutineContext) } +
                    tvButtons()
        )
    }

    /** The light for an LED strip, null if it isn't supported. */
    private fun LedStripSettings.toLightEntity(coroutineContext: CoroutineContext): LightEntity? {
        val model = model ?: return null
        val strip = LedStrip(
            coroutineContext = coroutineContext,
            model = model,
            link = BluetoothLedLink(context, address, model)
        )
        return LightEntity(
            key = 3 + number, // After the entities above
            name = if (number == 1) "LED Strip" else "LED Strip $number",
            objectId = if (number == 1) "led_strip" else "led_strip_$number",
            state = strip.state,
            setState = { strip.set(it) },
            onClose = { strip.close() }
        )
    }

    /** The keys of a Samsung TV remote, if the phone has an infrared sender. */
    private fun tvButtons(): List<ButtonEntity> {
        val sender = InfraredSender.find(context) ?: return emptyList()
        return SamsungKey.entries.map {
            ButtonEntity(
                key = 1000 + it.ordinal, // Leaves room for LED strips
                name = it.title,
                objectId = it.title.lowercase().replace(' ', '_'),
                icon = it.icon,
                onPress = { sender.press(it) }
            )
        }
    }

    private fun MicrophoneSettingsStore.toVoiceInput() = VoiceInputImpl(
        microphone = audioProcessingSettingsStore.toMicrophone(),
        wakeWord = MicroWakeWord(),
        availableWakeWords = { get().availableWakeWords(context) },
        availableStopWords = { get().availableStopWords(context) },
        activeWakeWords = activeWakeWords,
        activeStopWords = activeStopWords,
        muted = muted,
        sensitivity = sensitivity,
        // People wait for the wake sound before they speak, and it shouldn't be recorded
        streamFromWakeWord = { !playerSettingsStore.enableWakeSound.get() }
    )

    private fun AudioProcessingSettingsStore.toMicrophone() = audioRecordMicrophoneFlow(
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager,
        audioSource = audioSource,
        audioMode = audioMode,
        useSpeakerphone = speakerphone
    )

    private suspend fun PlayerSettingsStore.toVoiceOutput(): VoiceOutputImpl {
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
        )
    }
}