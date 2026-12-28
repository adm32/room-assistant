package com.example.ava.services

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.example.ava.MainActivity
import com.example.ava.hub.isHomeApp
import com.example.ava.notifications.showNotListeningNotification
import com.example.ava.settings.VoiceSatelliteSettingsStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

// The app opens within a second or two if it is allowed to
private val OPENS_WITHIN = 8.seconds

/** Whether the app was opened since its process started. */
@Volatile
internal var wasAppOpened = false

const val EXTRA_START_SATELLITE = "com.example.ava.START_SATELLITE"

/**
 * Opens the app to start the satellite. A service that is started in the background can't use the
 * microphone (Android 11 and above), it has to be started while the app is visible. Opening the app
 * from the background requires the permission to display over other apps. Shows a notification if
 * it didn't open.
 */
suspend fun Context.openAppToStartSatellite() {
    if (Settings.canDrawOverlays(this)) {
        // The home screen starts it as well, and shouldn't be covered
        val app = if (isHomeApp()) Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        else Intent(this, MainActivity::class.java)
        startActivity(
            app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_START_SATELLITE, true)
        )
        // Android doesn't tell if the maker of the phone prevented that
        delay(OPENS_WITHIN)
        if (wasAppOpened) return
    }
    Timber.w("Couldn't open the app to start the satellite")
    showNotListeningNotification(this)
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
