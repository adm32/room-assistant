package com.example.ava.hub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Duration.Companion.seconds

/** Without a charger the screen may turn off below this, in percent. */
internal const val EMPTY = 15
private val NOTICE_STAYS = 4.seconds

internal data class Battery(val level: Int, val isCharging: Boolean) {
    val canStayOn get() = isCharging || level > EMPTY
}

/** The battery of this device. */
internal fun Context.batteries(): Flow<Battery> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale
            trySend(Battery(level, intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0))
        }
    }
    val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    ContextCompat.registerReceiver(this@batteries, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    awaitClose { unregisterReceiver(receiver) }
}.distinctUntilChanged()

/** Tells for a moment that the charger was connected or that the battery is low. */
internal fun Flow<Battery>.notices(): Flow<IslandCharge?> {
    var before: Battery? = null
    return transformLatest { now ->
        val old = before
        before = now
        val isNews = old != null &&
                (now.isCharging && !old.isCharging || !now.canStayOn && old.canStayOn && !old.isCharging)
        if (isNews) {
            emit(IslandCharge(now.level, now.isCharging))
            delay(NOTICE_STAYS)
        }
        emit(null)
    }
}
