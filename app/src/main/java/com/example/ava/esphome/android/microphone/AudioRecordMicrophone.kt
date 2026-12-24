package com.example.ava.esphome.android.microphone

import android.Manifest
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.annotation.RequiresPermission
import com.example.ava.esphome.microphone.Microphone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import timber.log.Timber
import java.nio.ByteBuffer
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

const val DEFAULT_AUDIO_SOURCE = MediaRecorder.AudioSource.VOICE_RECOGNITION
const val DEFAULT_AUDIO_MODE = AudioManager.MODE_NORMAL
const val DEFAULT_SAMPLE_RATE_IN_HZ = 16000
const val DEFAULT_CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
const val DEFAULT_AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT

private const val BYTES_PER_SAMPLE = 2
private const val BUFFERED_SECONDS = 2
private val SILENCED_CHECK_EVERY = 20.seconds

fun audioRecordMicrophoneFlow(
    audioManager: AudioManager,
    audioSource: Flow<Int> = flowOf(DEFAULT_AUDIO_SOURCE),
    audioMode: Flow<Int> = flowOf(DEFAULT_AUDIO_MODE),
    useSpeakerphone: Flow<Boolean> = flowOf(false)
): Flow<Microphone> = combine(
    audioSource,
    audioMode,
    useSpeakerphone
) { audioSource, audioMode, useSpeakerPhone ->
    AudioRecordMicrophone(
        audioManager = audioManager,
        audioSource = audioSource,
        audioMode = audioMode,
        useSpeakerphone = useSpeakerPhone
    )
}

class AudioRecordMicrophone(
    val audioManager: AudioManager? = null,
    val audioSource: Int = DEFAULT_AUDIO_SOURCE,
    val audioMode: Int = DEFAULT_AUDIO_MODE,
    val useSpeakerphone: Boolean = false,
    val sampleRateInHz: Int = DEFAULT_SAMPLE_RATE_IN_HZ,
    val channelConfig: Int = DEFAULT_CHANNEL_CONFIG,
    val audioFormat: Int = DEFAULT_AUDIO_FORMAT
) : Microphone {
    private val bufferSize =
        AudioRecord.getMinBufferSize(sampleRateInHz, channelConfig, audioFormat)
    private val buffer = ByteBuffer.allocateDirect(bufferSize)
    private var audioRecord: AudioRecord? = null
    private var lastCheck = TimeSource.Monotonic.markNow()

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    override fun start() {
        audioManager?.apply {
            mode = audioMode
            setSpeakerphoneCompat(useSpeakerphone)
        }
        audioRecord = AudioRecord(
            audioSource,
            sampleRateInHz,
            channelConfig,
            audioFormat,
            // Sound is lost if it isn't read in time, for example while the phone is busy
            maxOf(bufferSize * 2, sampleRateInHz * BYTES_PER_SAMPLE * BUFFERED_SECONDS)
        ).apply {
            check(state == AudioRecord.STATE_INITIALIZED) { "Failed to initialize AudioRecord" }
            Timber.d("Starting microphone")
            lastCheck = TimeSource.Monotonic.markNow()
            startRecording()
        }
    }

    override fun read(): ByteBuffer {
        audioRecord?.let {
            val read = it.read(buffer, bufferSize)
            check(read >= 0) { "error reading audio, read: $read" }
            checkNotSilenced(it)
            // AudioRecord.read ignores the position and limit
            // of the buffer so manually update them.
            buffer.position(0)
            buffer.limit(read)
        } ?: error("Microphone not started")
        return buffer
    }

    /**
     * If another app also records, Android can give it all the sound and this one only silence. The
     * app that started last normally gets the sound, so failing here helps, because then the
     * microphone is started again.
     */
    private fun checkNotSilenced(audioRecord: AudioRecord) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || lastCheck.elapsedNow() < SILENCED_CHECK_EVERY) return
        lastCheck = TimeSource.Monotonic.markNow()
        check(audioRecord.activeRecordingConfiguration?.isClientSilenced != true) {
            "Another app is using the microphone"
        }
    }

    override fun stop() {
        audioRecord?.let {
            it.release()
            audioRecord = null
            Timber.d("Microphone stopped")
        }
        audioManager?.apply {
            mode = AudioManager.MODE_NORMAL
            setSpeakerphoneCompat(false)
        }
    }

    override fun close() {
        stop()
    }

    @Suppress("DEPRECATION")
    private fun AudioManager.setSpeakerphoneCompat(enable: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            isSpeakerphoneOn = enable
        } else if (enable) {
            availableCommunicationDevices.find { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let { setCommunicationDevice(it) }
        } else {
            clearCommunicationDevice()
        }
    }
}