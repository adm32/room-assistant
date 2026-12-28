package com.example.ava.hub

import android.Manifest
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.ava.MainActivity
import com.example.ava.hub.ui.AssistantDrop
import com.example.ava.hub.ui.HubActions
import com.example.ava.hub.ui.HubApp
import com.example.ava.hub.ui.HubHost
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.HubOption
import com.example.ava.hub.ui.HubScreen
import com.example.ava.hub.ui.HubSheet
import com.example.ava.hub.ui.HubTime
import com.example.ava.hub.ui.HubWallpaper
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import com.example.ava.hub.ui.makeLinkIcon
import com.example.ava.notifications.cancelNotListeningNotification
import com.example.ava.services.EXTRA_START_SATELLITE
import com.example.ava.services.wasAppOpened
import com.example.ava.ui.services.ServiceViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val DIM_AFTER = 2.minutes
private val DARK_AFTER = 30.seconds
private const val NIGHT_STARTS = 23
private const val NIGHT_ENDS = 7

/** Without a charger the screen may turn off below this, in percent. */
private const val EMPTY = 15
private const val FAINT = 0.01f
private const val LINK = "link:"

/** The app is in English, so the date is too. */
private val language = Locale.US

/** How the screen looks after nobody has touched it for a while. */
internal fun lookAfter(idle: kotlin.time.Duration, hour: Int, isBusy: Boolean, isDarkAtNight: Boolean) = when {
    idle < DARK_AFTER -> HubLook.NORMAL
    isBusy || isDarkAtNight && (hour >= NIGHT_STARTS || hour < NIGHT_ENDS) -> HubLook.DARK
    idle >= DIM_AFTER -> HubLook.DIM
    else -> HubLook.NORMAL
}

/** A place that moves by a few pixels each minute, so that nothing burns into the screen. */
internal fun placeAt(minute: Int) = Offset(((minute * 3) % 7 - 3).toFloat(), ((minute * 5) % 9 - 4).toFloat())

internal data class Battery(val level: Int, val isCharging: Boolean)

/** The home screen of a phone that is on all day: lamps, batteries, the computer, apps and the assistant. */
@AndroidEntryPoint
class HubActivity : ComponentActivity() {
    @Inject
    lateinit var hub: Hub

    @Inject
    lateinit var apps: HubApps

    @Inject
    lateinit var settings: HubSettingsStore

    private val serviceViewModel: ServiceViewModel by viewModels()
    private val sheet = HubSheet()
    private var touchedAt by mutableLongStateOf(SystemClock.elapsedRealtime())
    private var look by mutableStateOf(HubLook.NORMAL)
    private var isWaking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wasAppOpened = true
        cancelNotListeningNotification(this)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // The microphone only works for a service that was started while the app is visible
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            serviceViewModel.autoStartServiceIfRequired(force = intent.getBooleanExtra(EXTRA_START_SATELLITE, false))
        hub.start()
        apps.start()
        setContent {
            CompositionLocalProvider(LocalHubFonts provides hubFonts, LocalLightMaker provides androidLight) { Content() }
        }
    }

    override fun onStart() {
        super.onStart()
        touchedAt = SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        hub.isInFront.value = true
    }

    override fun onPause() {
        hub.isInFront.value = false
        super.onPause()
    }

    /** The home button was pressed. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sheet.close()
    }

    /** The first touch on a dark screen only wakes it up. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isWaking = look == HubLook.DARK
        touchedAt = SystemClock.elapsedRealtime()
        return isWaking || super.dispatchTouchEvent(event)
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Content() {
        val state by hub.state.collectAsStateWithLifecycle()
        val temperature by hub.temperature.collectAsStateWithLifecycle()
        val view by hub.assistant.collectAsStateWithLifecycle()
        val installed by apps.all.collectAsStateWithLifecycle()
        val options by settings.getFlow().collectAsStateWithLifecycle(null)
        val now by rememberTime()
        val battery by remember { battery() }.collectAsState(null)
        val wallpaper = rememberWallpaper()
        val cover = rememberCover()

        LaunchedEffect(view.phase) {
            // a film or the night stays dark, there only the assistant shines
            if (view.phase != AssistantPhase.HIDDEN && look != HubLook.DARK) touchedAt = SystemClock.elapsedRealtime()
        }
        LaunchedEffect(touchedAt, now, state.isBusy, options?.isDarkAtNight) {
            while (true) {
                val idle = (SystemClock.elapsedRealtime() - touchedAt).milliseconds
                look = lookAfter(idle, now.hour, state.isBusy, options?.isDarkAtNight ?: true)
                delay(if (idle < DARK_AFTER) DARK_AFTER - idle else 10.seconds)
            }
        }
        val isFaint = look == HubLook.DARK && view.phase == AssistantPhase.HIDDEN
        val staysOn = options?.staysOn ?: true && battery.let { it == null || it.isCharging || it.level > EMPTY }
        LaunchedEffect(isFaint, staysOn) { setScreen(isFaint, staysOn) }
        LaunchedEffect(look) {
            showBars(look == HubLook.NORMAL)
            hub.isDark.value = look == HubLook.DARK
        }

        val shown = state.copy(batteries = listOfNotNull(battery?.let(::thisPhone)) + state.batteries)
        val links = remember(state.links) { state.links.map { HubApp(LINK + it.url, it.name, makeLinkIcon()) } }
        // an app with the same name does it better
        val all = links.filter { link -> installed.none { it.label.equals(link.label, ignoreCase = true) } } + installed
        val keys = appsForHome(all.map { it.key to it.label }, options?.apps, state.apps)
        val onHome = keys.mapNotNull { key -> all.find { it.key == key } }
        BackHandler(enabled = sheet.isAnyOpen || isHomeApp()) { sheet.back() }

        val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).asPaddingValues()
        AssistantDrop(view, { hub.level }, camera = rememberCamera()) {
            HubScreen(
                state = shown,
                time = now.toHubTime(temperature),
                wallpaper = wallpaper,
                cover = cover?.takeIf { it.first == state.media?.cover }?.second,
                apps = onHome,
                allApps = all,
                options = rememberOptions(options ?: HubSettings()),
                host = remember { Host() }.also { it.onHome = keys },
                look = look,
                insets = insets,
                shift = placeAt(now.hour * 60 + now.minute),
                turnsPages = options?.turnsPages ?: true,
                sheet = sheet
            )
        }
    }

    private inner class Host : HubHost, HubActions by hub {
        var onHome = emptyList<String>()

        override fun open(url: String) {
            val uri = url.toUri()
            if (uri.scheme != "http" && uri.scheme != "https") return
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Timber.w(it, "Can't open the page") }
        }

        override fun launch(app: HubApp) =
            if (app.key.startsWith(LINK)) open(app.key.removePrefix(LINK)) else apps.launch(app)

        override fun about(app: HubApp) {
            if (!app.key.startsWith(LINK)) apps.about(app)
        }

        override fun place(app: HubApp, isOnHome: Boolean) {
            val new = if (isOnHome) onHome + app.key else onHome - app.key
            change { copy(apps = new) }
        }
    }

    private fun change(how: HubSettings.() -> HubSettings) {
        lifecycleScope.launch { settings.update { it.how() } }
    }

    @Composable
    private fun rememberOptions(now: HubSettings): List<HubOption> {
        val isHome = remember(sheet.isMenuOpen) { isHomeApp() }
        return remember(now, isHome) {
            listOf(
                HubOption("Keep the screen on", "It only gets darker when nobody is near", now.staysOn) {
                    change { copy(staysOn = !staysOn) }
                },
                HubOption("Night clock", "Only a faint clock from 23:00 to 7:00", now.isDarkAtNight) {
                    change { copy(isDarkAtNight = !isDarkAtNight) }
                },
                HubOption("Turn the pages", "Shows all widgets one after the other", now.turnsPages) {
                    change { copy(turnsPages = !turnsPages) }
                },
                HubOption("Assistant above other apps", "Shows it when you talk, whatever is open", now.showsAssistant) {
                    change { copy(showsAssistant = !showsAssistant) }
                },
                HubOption(if (isHome) "Choose another home app" else "Use as the home screen", "", null) {
                    openHomeAppChoice()
                },
                HubOption("Room Assistant", "Voice, LED strips and updates", null) {
                    startActivity(Intent(this, MainActivity::class.java))
                }
            )
        }
    }

    @Composable
    private fun rememberTime() = produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            val next = value.plusMinutes(1).withSecond(0).withNano(0)
            delay(Duration.between(value, next).toMillis().coerceAtLeast(1) + 20)
        }
    }

    @Composable
    private fun rememberWallpaper(): HubWallpaper? {
        val picture by hub.wallpaper.collectAsStateWithLifecycle()
        return produceState<HubWallpaper?>(null, picture) {
            val (width, height) = screenSize()
            value = withContext(Dispatchers.Default) {
                val bitmap = picture?.let { decodeToFill(it.data, width, height) }
                picture?.let { if (bitmap != null) setSystemWallpaper(it.name, bitmap) }
                (bitmap ?: eveningSky(width, height)).toWallpaper()
            }
        }.value
    }

    /** Android shows it for a moment when an app opens or closes, so it should be the same. */
    private suspend fun setSystemWallpaper(name: String, bitmap: Bitmap) {
        if (!isHomeApp() || settings.systemWallpaper.get() == name) return
        runCatching {
            WallpaperManager.getInstance(this).setBitmap(bitmap, null, true, WallpaperManager.FLAG_SYSTEM)
            settings.systemWallpaper.set(name)
        }.onFailure { Timber.w(it, "Can't change the wallpaper") }
    }

    @Composable
    private fun rememberCover(): Pair<String, ImageBitmap>? {
        val picture by hub.cover.collectAsStateWithLifecycle()
        return produceState<Pair<String, ImageBitmap>?>(null, picture) {
            value = withContext(Dispatchers.Default) {
                picture?.let { new ->
                    android.graphics.BitmapFactory.decodeByteArray(new.data, 0, new.data.size)
                        ?.let { new.name to it.asImageBitmap() }
                }
            }
        }.value
    }

    /** Where the camera looks through the screen, the assistant comes out of it. */
    @Composable
    private fun rememberCamera(): DpOffset? {
        val density = LocalDensity.current
        return remember { cameraOf(windowManager.defaultDisplayCutout()) }?.let {
            with(density) { DpOffset(it.x.toDp(), it.y.toDp()) }
        }
    }

    private fun battery() = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale
                trySend(Battery(level, intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0))
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ContextCompat.registerReceiver(this@HubActivity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    private fun thisPhone(battery: Battery) = HubBattery(
        id = "",
        name = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL,
        art = "android",
        level = battery.level,
        isCharging = battery.isCharging
    )

    private fun setScreen(isFaint: Boolean, staysOn: Boolean) {
        if (staysOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = if (isFaint) FAINT else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    private fun showBars(isShown: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        isAppearanceLightStatusBars = false
        isAppearanceLightNavigationBars = false
        if (isShown) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
    }
}

internal fun LocalDateTime.toHubTime(temperature: String) = HubTime(
    time = format(DateTimeFormatter.ofPattern("H:mm")),
    date = listOf(format(DateTimeFormatter.ofPattern("EEEE, MMMM d", language)), temperature)
        .filter { it.isNotEmpty() }.joinToString("  ·  "),
    letters = (6L downTo 0L).map { minusDays(it).dayOfWeek.getDisplayName(TextStyle.NARROW, language) }
)
