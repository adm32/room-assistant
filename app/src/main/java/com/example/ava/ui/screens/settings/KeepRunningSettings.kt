package com.example.ava.ui.screens.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.ava.R
import com.example.ava.ui.screens.settings.components.SettingItem

private fun Context.ignoresBatteryLimits() =
    getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

/** The system settings that let the satellite run all the time and restart by itself. */
@SuppressLint("BatteryLife") // The app is useless if it is stopped, and isn't on Google Play
@Composable
fun KeepRunningSettings() {
    val context = LocalContext.current
    var canRestart by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var ignoresBatteryLimits by remember { mutableStateOf(context.ignoresBatteryLimits()) }
    // The user returns from the system settings
    LifecycleResumeEffect(Unit) {
        canRestart = Settings.canDrawOverlays(context)
        ignoresBatteryLimits = context.ignoresBatteryLimits()
        onPauseOrDispose { }
    }

    fun openSystemSetting(action: String) =
        context.startActivity(Intent(action, "package:${context.packageName}".toUri()))

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingItem(
            modifier = Modifier.clickable {
                openSystemSetting(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            },
            name = stringResource(R.string.label_allow_restart),
            description = stringResource(R.string.description_allow_restart),
            value = allowedText(canRestart)
        )
        SettingItem(
            modifier = Modifier.clickable {
                if (!ignoresBatteryLimits)
                    openSystemSetting(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            },
            name = stringResource(R.string.label_battery_limits),
            description = stringResource(R.string.description_battery_limits),
            value = allowedText(ignoresBatteryLimits)
        )
        if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
            SettingItem(
                modifier = Modifier.clickable {
                    openSystemSetting(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                },
                name = stringResource(R.string.label_xiaomi_settings),
                description = stringResource(R.string.description_xiaomi_settings)
            )
        }
    }
}

@Composable
internal fun allowedText(allowed: Boolean) =
    stringResource(if (allowed) R.string.label_allowed else R.string.label_tap_to_allow)
