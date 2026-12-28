package com.example.ava.hub

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PointF
import android.os.Build
import android.provider.Settings
import android.view.DisplayCutout
import android.view.WindowManager
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.example.ava.R
import com.example.ava.hub.ui.HubFonts
import timber.log.Timber

/** Android only offers it as the home app while this is turned on. */
private const val HOME_ALIAS = "com.example.ava.hub.HomeAlias"
private const val MOUSE_ACTIVITY = "com.example.ava.hub.MouseActivity"

val hubFonts = HubFonts(
    text = FontFamily(Font(R.font.hub_text, FontWeight.Bold)),
    display = FontFamily(Font(R.font.hub_display, FontWeight.Bold))
)

/** Whether the home button opens this app. */
fun Context.isHomeApp(): Boolean {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
}

private fun Context.offerAsHomeApp() = packageManager.setComponentEnabledSetting(
    ComponentName(packageName, HOME_ALIAS), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP
)

/** Shows the trackpad among the apps. Nobody without a computer that knows it needs that. */
internal fun Context.offerMouse() = packageManager.setComponentEnabledSetting(
    ComponentName(packageName, MOUSE_ACTIVITY), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP
)

/** Android's own question whether this should be the home app, null if there is none. */
fun Context.homeAppQuestion(): Intent? {
    offerAsHomeApp()
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || isHomeApp()) return null
    val roles = getSystemService(RoleManager::class.java)
    return if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) roles.createRequestRoleIntent(RoleManager.ROLE_HOME) else null
}

/** The list of home apps in Android's settings. */
fun Context.openHomeAppChoice() {
    offerAsHomeApp()
    for (action in listOf(Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS))
        if (runCatching { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Timber.w(it, "Can't open $action") }.isSuccess) return
}

@Suppress("DEPRECATION") // The new way needs a visible window
internal fun WindowManager.defaultDisplayCutout(): DisplayCutout? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) defaultDisplay.cutout else null

/** The middle of the camera in pixels if it is at the top of the screen. */
internal fun cameraOf(cutout: DisplayCutout?): PointF? {
    if (cutout == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val hole = cutout.boundingRectTop
    return if (hole.isEmpty) null else PointF(hole.exactCenterX(), hole.exactCenterY())
}
