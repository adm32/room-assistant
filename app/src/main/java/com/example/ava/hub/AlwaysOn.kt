package com.example.ava.hub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.ava.diagnostics.LastProblem
import com.example.ava.permissions.SystemSetting
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Pressing the power button again within this time turns the screen off for good. */
private val OFF_WITHIN = 2.seconds

/** Some phones don't open it at the first time, or open it without turning the screen on. */
private val TRIES_AGAIN_AFTER = listOf(900.milliseconds, 1600.milliseconds, 3500.milliseconds)
private const val WAKES_FOR = 1000L

/** What the always-on display can't do without, and where the user can change it. */
internal enum class AlwaysOnLack(val note: String, val open: (Context) -> Unit) {
    HOME("Only works as the phone's home screen. Tap and choose Room Assistant.", { it.openHomeAppChoice() }),
    XIAOMI(
        "Tap and allow \"Show on Lock screen\" and \"Open new windows while running in the background\".",
        { SystemSetting.XIAOMI_WINDOWS.open(it) }
    )
}

/** Null if it can open. */
internal fun Context.alwaysOnLack() = when {
    !isHomeApp() -> AlwaysOnLack.HOME
    !SystemSetting.XIAOMI_WINDOWS.isAllowed(this) -> AlwaysOnLack.XIAOMI
    else -> null
}

internal enum class AfterOff { SHOW_LINES, SHOW_ALL, STAY_OFF }

/**
 * What happens when the screen was turned off. If the thin lines have been there [linesFor] some time,
 * the button was pressed again: that shows everything, or nothing if it was pressed twice.
 */
internal fun afterScreenOff(linesFor: Duration?, isWanted: Boolean) = when {
    linesFor != null -> if (linesFor > OFF_WITHIN) AfterOff.SHOW_ALL else AfterOff.STAY_OFF
    isWanted -> AfterOff.SHOW_LINES
    else -> AfterOff.STAY_OFF
}

/**
 * Opens the always-on display when the screen is turned off. Android only lets its own apps draw while
 * the screen sleeps, so it is turned on again at once, with thin lines on black.
 */
@Singleton
class AlwaysOn @Inject constructor(
    @ApplicationContext private val context: Context,
    private val hub: Hub,
    private val settings: HubSettingsStore,
    private val lastProblem: LastProblem
) {
    private val isStarted = AtomicBoolean()
    private val power = context.getSystemService(PowerManager::class.java)

    /** As long as the app runs. The next time the screen is turned off, it doesn't try the last one again. */
    fun start() {
        if (!isStarted.getAndSet(true)) MainScope().launch { screenOffs().collectLatest { onScreenOff() } }
    }

    private fun screenOffs() = callbackFlow<Unit> {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1 }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { context.unregisterReceiver(receiver) }
    }

    private suspend fun onScreenOff() {
        val linesFor = linesSince?.let { (SystemClock.elapsedRealtime() - it).milliseconds }
        // while the lines are there, this is still what was open before them
        if (linesFor == null) isAboveHome = hub.isHomeInFront
        linesSince = null
        val isWanted = settings.isAlwaysOn.get() && context.isHomeApp() && context.batteries().first().canStayOn
        val next = afterScreenOff(linesFor, isWanted)
        Timber.d("The screen was turned off: $next")
        isOff = next == AfterOff.STAY_OFF
        if (isOff) return
        val before = timesOpened
        val isWaking = next == AfterOff.SHOW_ALL
        hub.sheet.close()
        open(isWaking)
        for (time in TRIES_AGAIN_AFTER) {
            delay(time)
            // if it isn't open but the screen is on, somebody has turned it on
            if (power.isInteractive) return
            if (timesOpened == before) open(isWaking) else turnOn()
        }
        delay(TRIES_AGAIN_AFTER.first())
        // Android and Xiaomi don't say so when they keep an app from opening
        if (!power.isInteractive) lastProblem.record(
            (if (timesOpened == before) "The phone didn't open the always-on display" else "The phone didn't turn on for the always-on display") +
                    context.alwaysOnLack()?.let { ", missing: $it" }.orEmpty()
        )
    }

    private fun open(isWaking: Boolean) {
        val intent = Intent(context, AlwaysOnActivity::class.java).putExtra(EXTRA_WAKE, isWaking).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
        runCatching { context.startActivity(intent) }.onFailure { Timber.w(it, "Can't open the always-on display") }
    }

    @Suppress("DEPRECATION") // the activity asks for it the new way, this is for phones that don't listen to that
    private fun turnOn() {
        runCatching {
            power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "RoomAssistant:AlwaysOn")
                .acquire(WAKES_FOR)
        }.onFailure { Timber.w(it, "Can't turn the screen on") }
    }

    companion object {
        internal const val EXTRA_WAKE = "wake"

        /** Since when the thin lines are what the screen shows, null if they aren't. */
        internal var linesSince: Long? = null
        internal var timesOpened = 0

        /** The user wants the screen to be off, so the next time it is on it shows everything. */
        internal var isOff = false

        /** Whether the home screen was open when the screen was turned off. */
        internal var isAboveHome = true

        /** When it has turned into the home screen. */
        internal var leftAt: Long? = null
    }
}
