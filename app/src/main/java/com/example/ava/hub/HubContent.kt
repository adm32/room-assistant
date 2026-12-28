package com.example.ava.hub

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ava.hub.ui.HubApp
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.HubTime
import com.example.ava.hub.ui.HubWallpaper
import com.example.ava.hub.ui.makeLinkIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

// What the home screen and the always-on display have in common

private const val NIGHT_STARTS = 23
private const val NIGHT_ENDS = 7

/** The key of something that isn't an app but opens a page. */
internal const val LINK = "link:"

/** The app is in English, so the date is too. */
private val language = Locale.US

internal fun isNight(hour: Int) = hour >= NIGHT_STARTS || hour < NIGHT_ENDS

internal fun LocalDateTime.toHubTime(temperature: String) = HubTime(
    time = format(DateTimeFormatter.ofPattern("H:mm")),
    date = listOf(format(DateTimeFormatter.ofPattern("EEEE, MMMM d", language)), temperature)
        .filter { it.isNotEmpty() }.joinToString("  ·  "),
    letters = (6L downTo 0L).map { minusDays(it).dayOfWeek.getDisplayName(TextStyle.NARROW, language) }
)

/** Changes once per minute. */
@Composable
internal fun rememberTime(): State<LocalDateTime> = produceState(LocalDateTime.now()) {
    while (true) {
        value = LocalDateTime.now()
        val next = value.plusMinutes(1).withSecond(0).withNano(0)
        delay(Duration.between(value, next).toMillis().coerceAtLeast(1) + 20)
    }
}

/** The picture of what is playing. */
@Composable
internal fun rememberCover(hub: Hub, media: HubMedia?): ImageBitmap? {
    val song by hub.phoneSong.collectAsStateWithLifecycle()
    val picture by hub.cover.collectAsStateWithLifecycle()
    val cover = produceState<Pair<String, ImageBitmap>?>(null, picture) {
        value = withContext(Dispatchers.Default) {
            picture?.let { new ->
                BitmapFactory.decodeByteArray(new.data, 0, new.data.size)?.let { new.name to it.asImageBitmap() }
            }
        }
    }.value
    if (media != null && media == song?.media) return song?.cover
    return cover?.takeIf { it.first == media?.cover }?.second
}

/** Where the camera looks through the screen, the assistant comes out of it. */
@Composable
internal fun rememberCamera(): DpOffset? {
    val context = LocalContext.current
    val density = LocalDensity.current
    return remember { cameraOf(context.getSystemService(WindowManager::class.java).defaultDisplayCutout()) }?.let {
        with(density) { DpOffset(it.x.toDp(), it.y.toDp()) }
    }
}

internal class ShownApps(val all: List<HubApp>, val onHome: List<HubApp>)

/** All apps and pages, and those that are on the home screen. */
@Composable
internal fun rememberApps(state: State<HubState>, installed: List<HubApp>, chosen: List<String>?): ShownApps {
    val pages by remember { derivedStateOf { state.value.links } }
    val names by remember { derivedStateOf { state.value.apps } }
    val links = remember(pages) { pages.map { HubApp(LINK + it.url, it.name, makeLinkIcon()).withLines() } }
    return remember(links, installed, chosen, names) {
        // an app with the same name does it better
        val all = links.filter { link -> installed.none { it.label.equals(link.label, ignoreCase = true) } } + installed
        // a page that has become an app stays where it was
        val now = pages.associate { page -> LINK + page.url to installed.find { it.label.equals(page.name, ignoreCase = true) }?.key }
        val keys = appsForHome(all.map { it.key to it.label }, chosen?.map { now[it] ?: it }, names)
        ShownApps(all, keys.mapNotNull { key -> all.find { it.key == key } })
    }
}

/** The batteries begin with the one of this device. */
internal fun HubState.withPhone(battery: Battery?, context: Context) =
    if (battery == null) this else copy(batteries = listOf(context.thisPhone(battery)) + batteries)

private fun Context.thisPhone(battery: Battery) = HubBattery(
    id = "",
    name = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL,
    art = "android",
    level = battery.level,
    isCharging = battery.isCharging
)

/** The computer's wallpaper, or an evening sky until it has sent one. */
@Composable
internal fun rememberWallpaper(hub: Hub): HubWallpaper? {
    val picture by hub.wallpaper.collectAsStateWithLifecycle()
    return produceState(hub.shownWallpaper, picture) {
        value = hub.prepareWallpaper()
    }.value
}

/** For the home screen and the lock screen, but only once for each picture. */
internal suspend fun Context.setSystemWallpaper(settings: HubSettingsStore, name: String, bitmap: Bitmap) {
    val done = "$name on both"
    if (settings.systemWallpaper.get() == done) return
    runCatching {
        withContext(Dispatchers.IO) {
            WallpaperManager.getInstance(this@setSystemWallpaper)
                .setBitmap(bitmap, null, true, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
        }
        settings.systemWallpaper.set(done)
    }.onFailure { Timber.w(it, "Can't change the wallpaper") }
}

/** There is no official way, but launchers have always done it like this. */
@SuppressLint("PrivateApi", "WrongConstant")
internal fun Context.openNotifications() {
    runCatching {
        Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel")
            .invoke(getSystemService("statusbar"))
    }.onFailure { Timber.w(it, "Can't open the notifications") }
}

private val LIGHT_SETTLES = 1.5.seconds

/** How bright the thin lines have to be in a room this bright. It is only as dark as the lines can still be seen. */
internal fun brightnessFor(lux: Float) = when {
    lux < 2 -> 0.03f
    lux < 15 -> 0.07f
    lux < 80 -> 0.15f
    lux < 400 -> 0.3f
    lux < 2000 -> 0.5f
    else -> 0.9f
}

/** For the screen's window: Android decides while it is lit, and the light in the room for the lines and the faint clock. */
@Composable
internal fun rememberBrightness(look: HubLook): Float {
    if (look.isLit) return WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    val context = LocalContext.current
    val light by remember { context.roomLight() }.collectAsState(null)
    val lines = light ?: brightnessFor(5f)
    return if (look == HubLook.DARK) (lines / 2).coerceAtLeast(0.02f) else lines
}

@OptIn(FlowPreview::class)
private fun Context.roomLight(): Flow<Float> = callbackFlow {
    val sensors = getSystemService(SensorManager::class.java)
    val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            trySend(event.values[0])
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    sensors.getDefaultSensor(Sensor.TYPE_LIGHT)
        ?.let { sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL) }
    awaitClose { sensors.unregisterListener(listener) }
}.map { brightnessFor(it) }.distinctUntilChanged().let { light ->
    var isFirst = true
    light.debounce { if (isFirst) 0.seconds.also { isFirst = false } else LIGHT_SETTLES }
}
