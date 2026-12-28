package com.example.ava.services

import android.app.NotificationManager
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.example.ava.diagnostics.LastProblem
import com.example.ava.esphome.Connected
import com.example.ava.esphome.Disconnected
import com.example.ava.esphome.EspHomeDevice
import com.example.ava.esphome.Stopped
import com.example.ava.hub.AlwaysOn
import com.example.ava.hub.AssistantOverlay
import com.example.ava.hub.Hub
import com.example.ava.hub.HubSettingsStore
import com.example.ava.hub.IslandOverlay
import com.example.ava.hub.isHomeApp
import com.example.ava.notifications.createVoiceSatelliteServiceNotification
import com.example.ava.notifications.createVoiceSatelliteServiceNotificationChannel
import com.example.ava.nsd.NsdRegistration
import com.example.ava.nsd.registerVoiceSatelliteNsd
import com.example.ava.settings.VoiceSatelliteSettings
import com.example.ava.settings.VoiceSatelliteSettingsStore
import com.example.ava.tasker.observeTaskerState
import com.example.ava.updates.Updates
import com.example.ava.utils.setTrustAllSSLCertificates
import com.example.ava.utils.translate
import com.example.ava.wakelocks.WifiWakeLock
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject

@androidx.annotation.OptIn(UnstableApi::class)
@AndroidEntryPoint
class VoiceSatelliteService() : LifecycleService() {
    @Inject
    lateinit var satelliteSettingsStore: VoiceSatelliteSettingsStore

    @Inject
    lateinit var deviceBuilder: DeviceBuilder

    @Inject
    lateinit var updates: Updates

    @Inject
    lateinit var lastProblem: LastProblem

    @Inject
    lateinit var hub: Hub

    @Inject
    lateinit var hubSettingsStore: HubSettingsStore

    private val wifiWakeLock = WifiWakeLock()
    private var voiceSatelliteNsd = AtomicReference<NsdRegistration?>(null)
    private val _voiceSatellite = MutableStateFlow<EspHomeDevice?>(null)
    private var isStarting = false
    private var satelliteJob: Job? = null

    val voiceSatelliteState = _voiceSatellite.flatMapLatest {
        it?.voiceAssistant?.state ?: flowOf(Stopped)
    }

    val voiceTimers = _voiceSatellite.flatMapLatest {
        it?.voiceAssistant?.allTimers ?: flowOf(listOf())
    }

    fun startVoiceSatellite() {
        val serviceIntent = Intent(this, this::class.java)
        applicationContext.startForegroundService(serviceIntent)
    }

    fun stopVoiceSatellite() {
        val satellite = _voiceSatellite.getAndUpdate { null }
        if (satellite != null) {
            Timber.d("Stopping voice satellite")
            satelliteJob?.cancel()
            satellite.close()
            voiceSatelliteNsd.getAndSet(null)?.unregister(this)
            wifiWakeLock.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        wifiWakeLock.create(applicationContext, TAG)
        createVoiceSatelliteServiceNotificationChannel(this)
        updateNotificationOnStateChanges()
        startNetworkSettingsObserver()
        startTaskerStateObserver()
        startUpdates()
        startShowingAssistant()
    }

    class VoiceSatelliteBinder(val service: VoiceSatelliteService) : Binder()

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return VoiceSatelliteBinder(this)
    }

    @androidx.annotation.RequiresPermission(android.Manifest.permission.RECORD_AUDIO)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Restarted by the system after it was killed
            Timber.d("Restarting voice satellite")
            // Goes on after this service has stopped
            CoroutineScope(Dispatchers.Default).launch { applicationContext.openAppToStartSatellite() }
            stopSelf()
            super.onStartCommand(intent, flags, startId)
            return START_NOT_STICKY
        }
        lifecycleScope.launch {
            // Already started, or about to be? Starting takes a moment, and a second assistant
            // couldn't use the same port.
            if (_voiceSatellite.value == null && !isStarting) {
                isStarting = true
                Timber.d("Starting voice satellite")
                startForeground(
                    2,
                    createVoiceSatelliteServiceNotification(
                        this@VoiceSatelliteService,
                        Stopped.translate(resources)
                    )
                )
                satelliteSettingsStore.ensureMacAddressIsSet()
                val settings = satelliteSettingsStore.get()
                _voiceSatellite.value = startSatellite()
                voiceSatelliteNsd.set(registerVoiceSatelliteNsd(settings))
                wifiWakeLock.acquire()
                isStarting = false
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /** Returns the first one, [_voiceSatellite] gets the ones after an error. */
    @androidx.annotation.RequiresPermission(android.Manifest.permission.RECORD_AUDIO)
    private suspend fun startSatellite(): EspHomeDevice {
        val first = CompletableDeferred<EspHomeDevice>()
        satelliteJob?.cancel()
        satelliteJob = lifecycleScope.launch {
            keepRunning(lifecycleScope.coroutineContext, lastProblem::record) { context ->
                deviceBuilder.buildVoiceSatellite(context).apply {
                    start()
                    if (!first.complete(this)) _voiceSatellite.value = this
                }
            }
        }
        return first.await()
    }

    fun startNetworkSettingsObserver() = satelliteSettingsStore.trustAllSSLCerts.onEach {
        setTrustAllSSLCertificates(it)
    }.launchIn(lifecycleScope)

    private fun startTaskerStateObserver() = lifecycleScope.launch {
        _voiceSatellite.collectLatest { it?.observeTaskerState(this@VoiceSatelliteService) }
    }

    /** Looks for updates while the satellite runs, and doesn't interrupt it if it is in use. */
    private fun startUpdates() = lifecycleScope.launch {
        _voiceSatellite.collectLatest { satellite ->
            if (satellite != null) updates.run(isBusy = {
                hub.state.value.isBusy ||
                        satellite.voiceAssistant.state.first() !in listOf(Connected, Disconnected) ||
                        satellite.voiceAssistant.allTimers.first().isNotEmpty()
            })
        }
    }

    /** On the home screen, or on top of other apps. */
    private fun startShowingAssistant() {
        if (isHomeApp()) hub.start()
        _voiceSatellite.onEach { hub.use(it?.voiceAssistant) }.launchIn(lifecycleScope)
        // the assistant is above the island
        lifecycleScope.launch { IslandOverlay(this@VoiceSatelliteService, hub, hubSettingsStore).run() }
        lifecycleScope.launch { AssistantOverlay(this@VoiceSatelliteService, hub, hubSettingsStore).run() }
        lifecycleScope.launch { AlwaysOn(this@VoiceSatelliteService, hubSettingsStore, lastProblem).run() }
    }

    private fun updateNotificationOnStateChanges() = _voiceSatellite
        .flatMapLatest {
            it?.voiceAssistant?.state ?: emptyFlow()
        }
        .onEach {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
                2,
                createVoiceSatelliteServiceNotification(
                    this,
                    it.translate(resources)
                )
            )
        }
        .launchIn(lifecycleScope)

    private fun registerVoiceSatelliteNsd(settings: VoiceSatelliteSettings) =
        registerVoiceSatelliteNsd(
            context = this,
            name = settings.name,
            port = settings.serverPort,
            macAddress = settings.macAddress
        )

    override fun onDestroy() {
        _voiceSatellite.getAndUpdate { null }?.close()
        voiceSatelliteNsd.getAndSet(null)?.unregister(this)
        wifiWakeLock.release()
        super.onDestroy()
    }

    companion object {
        const val TAG = "VoiceSatelliteService"
    }
}