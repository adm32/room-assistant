package com.example.ava.permissions

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.net.toUri
import com.example.ava.R
import timber.log.Timber

private val isXiaomi = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

// Xiaomi's own permissions, which Android has no names for
private const val XIAOMI_AUTOSTART = 10008
private const val XIAOMI_SHOW_WHEN_LOCKED = 10020
private const val XIAOMI_OPEN_FROM_BACKGROUND = 10021

/**
 * What the satellite needs to run all the time, come back by itself and stay up to date, and which
 * Android only lets the user turn on.
 */
enum class SystemSetting(@param:StringRes val description: Int) {
    RESTART(R.string.setup_restart) {
        override fun isAllowed(context: Context) = Settings.canDrawOverlays(context)
        override fun intents(context: Context) = listOf(context.settingIntent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
    },
    XIAOMI_WINDOWS(R.string.setup_xiaomi_windows) {
        override fun isAllowed(context: Context) = context.xiaomiAllows(XIAOMI_OPEN_FROM_BACKGROUND) &&
                context.xiaomiAllows(XIAOMI_SHOW_WHEN_LOCKED)

        override fun intents(context: Context) = listOf(
            Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", context.packageName),
            context.settingIntent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        )
    },
    XIAOMI_AUTOSTARTS(R.string.setup_xiaomi_autostart) {
        override fun isAllowed(context: Context) = context.xiaomiAllows(XIAOMI_AUTOSTART)
        override fun intents(context: Context) = listOf(
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
            context.settingIntent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        )
    },
    BATTERY(R.string.setup_battery) {
        override fun isAllowed(context: Context) = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)

        @SuppressLint("BatteryLife") // The app is useless if it is stopped, and isn't on Google Play
        override fun intents(context: Context) =
            listOf(context.settingIntent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS))
    },
    UPDATES(R.string.setup_updates) {
        override fun isAllowed(context: Context) = context.packageManager.canRequestPackageInstalls()
        override fun intents(context: Context) =
            listOf(context.settingIntent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
    };

    abstract fun isAllowed(context: Context): Boolean

    /** The screens where it can be turned on, best first. A phone may not have all of them. */
    protected abstract fun intents(context: Context): List<Intent>

    fun open(context: Context) {
        intents(context).firstOrNull { intent ->
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Timber.w(it, "Can't open $name") }.isSuccess
        }
    }

    companion object {
        /** Whether the app can open by itself, for example after an update. */
        fun canRestart(context: Context) = RESTART.isAllowed(context) && XIAOMI_WINDOWS.isAllowed(context)
    }
}

private fun Context.settingIntent(action: String) = Intent(action, "package:$packageName".toUri())

/** Other phones, and versions of Xiaomi's Android that don't tell, count as allowed. */
private fun Context.xiaomiAllows(permission: Int): Boolean = !isXiaomi || runCatching {
    AppOpsManager::class.java
        .getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
        .invoke(getSystemService(AppOpsManager::class.java), permission, Process.myUid(), packageName)
}.onFailure { Timber.w(it, "Can't check Xiaomi's permission $permission") }
    .getOrNull().let { it == null || it == AppOpsManager.MODE_ALLOWED }
