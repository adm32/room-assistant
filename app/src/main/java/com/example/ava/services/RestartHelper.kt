package com.example.ava.services

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.example.ava.MainActivity
import com.example.ava.settings.VoiceSatelliteSettingsStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

const val EXTRA_START_SATELLITE = "com.example.ava.START_SATELLITE"

/**
 * Opens the app to start the satellite. A service that is started in the background can't use the
 * microphone (Android 11 and above), it has to be started while the app is visible. Opening the app
 * from the background requires the permission to display over other apps.
 */
fun Context.openAppToStartSatellite() {
    if (!Settings.canDrawOverlays(this)) {
        Timber.w("Can't restart the satellite without permission to display over other apps")
        return
    }
    startActivity(
        Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_START_SATELLITE, true)
    )
}

/** Starts the satellite after the device has booted or the app was updated, if autostart is on. */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject
    lateinit var satelliteSettingsStore: VoiceSatelliteSettingsStore

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED))
            return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                if (satelliteSettingsStore.get().autoStart)
                    context.openAppToStartSatellite()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
