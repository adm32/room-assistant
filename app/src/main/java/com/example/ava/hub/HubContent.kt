package com.example.ava.hub

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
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
import com.example.ava.hub.ui.HubTime
import com.example.ava.hub.ui.makeLinkIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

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
internal fun rememberApps(state: HubState, installed: List<HubApp>, chosen: List<String>?): ShownApps {
    val links = remember(state.links) { state.links.map { HubApp(LINK + it.url, it.name, makeLinkIcon()).withLines() } }
    return remember(links, installed, chosen, state.apps) {
        // an app with the same name does it better
        val all = links.filter { link -> installed.none { it.label.equals(link.label, ignoreCase = true) } } + installed
        val keys = appsForHome(all.map { it.key to it.label }, chosen, state.apps)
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
