package com.example.ava.hub

import android.Manifest
import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.ava.MainActivity
import com.example.ava.hub.ui.AssistantDrop
import com.example.ava.hub.ui.HubActions
import com.example.ava.hub.ui.HubApp
import com.example.ava.hub.ui.HubHost
import com.example.ava.hub.ui.HubIsland
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.HubOption
import com.example.ava.hub.ui.HubScreen
import com.example.ava.hub.ui.HubSheet
import com.example.ava.hub.ui.HubWallpaper
import com.example.ava.hub.ui.ISLAND_AT_REST
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import com.example.ava.notifications.cancelNotListeningNotification
import com.example.ava.services.EXTRA_START_SATELLITE
import com.example.ava.services.wasAppOpened
import com.example.ava.ui.services.ServiceViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Duration
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val DIM_AFTER = 10.minutes
private val DARK_AFTER = 30.seconds
/** How the screen looks after nobody has touched it for a while. */
internal fun lookAfter(idle: kotlin.time.Duration, hour: Int, isBusy: Boolean, isDarkAtNight: Boolean) = when {
    idle < DARK_AFTER -> HubLook.NORMAL
    isBusy || isDarkAtNight && isNight(hour) -> HubLook.DARK
    idle >= DIM_AFTER -> HubLook.DIM
    else -> HubLook.NORMAL
}

/** A place that moves by a few pixels each minute, so that nothing burns into the screen. */
internal fun placeAt(minute: Int) = Offset(((minute * 3) % 7 - 3).toFloat(), ((minute * 5) % 9 - 4).toFloat())

/** The home screen of a phone that is on all day: lamps, batteries, the computer, apps and the assistant. */
@AndroidEntryPoint
class HubActivity : ComponentActivity() {
    @Inject
    lateinit var hub: Hub

    @Inject
    lateinit var apps: HubApps

    @Inject
    lateinit var settings: HubSettingsStore

    @Inject
    lateinit var phone: PhoneMedia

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
        window.attributes = window.attributes.beSmooth(this).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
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
        val island by hub.island.collectAsStateWithLifecycle()
        val hasIsland by hub.showsIsland.collectAsStateWithLifecycle()
        val installed by apps.all.collectAsStateWithLifecycle()
        val options by settings.getFlow().collectAsStateWithLifecycle(null)
        val now by rememberTime()
        val battery by remember { batteries() }.collectAsState(null)
        val wallpaper = rememberWallpaper()
        val cover = rememberCover(hub, state.media)
        val shownApps = rememberApps(state, installed, options?.apps)

        LaunchedEffect(view.phase) {
            // a film or the night stays dark, there only the assistant shines
            if (view.phase != AssistantPhase.HIDDEN && look != HubLook.DARK) touchedAt = SystemClock.elapsedRealtime()
        }
        val isRinging = island.timer?.isRinging == true
        LaunchedEffect(isRinging) { if (isRinging) touchedAt = SystemClock.elapsedRealtime() }
        LaunchedEffect(touchedAt, now, state.isBusy, options?.isDarkAtNight) {
            while (true) {
                val idle = (SystemClock.elapsedRealtime() - touchedAt).milliseconds
                look = lookAfter(idle, now.hour, state.isBusy, options?.isDarkAtNight ?: true)
                delay(if (idle < DARK_AFTER) DARK_AFTER - idle else 10.seconds)
            }
        }
        val isFaint = look == HubLook.DARK && view.phase == AssistantPhase.HIDDEN
        val staysOn = options?.staysOn ?: true && battery?.canStayOn ?: true
        LaunchedEffect(isFaint, staysOn) { setScreen(isFaint, staysOn) }
        LaunchedEffect(look, hasIsland) { showBars(look == HubLook.NORMAL, hasIsland) }
        LifecycleResumeEffect(look) {
            hub.show(this@HubActivity, look)
            onPauseOrDispose { hub.show(this@HubActivity, null) }
        }

        BackHandler(enabled = sheet.isAnyOpen || isHomeApp()) { sheet.back() }

        val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).asPaddingValues()
        val camera = rememberCamera()
        AssistantDrop(view, { hub.level }, camera = camera, rest = if (hasIsland) ISLAND_AT_REST else null, colors = { hub.glow }) {
            HubScreen(
                state = state.withPhone(battery, this),
                time = now.toHubTime(temperature),
                wallpaper = wallpaper,
                cover = cover,
                apps = shownApps.onHome,
                allApps = shownApps.all,
                options = rememberOptions(options ?: HubSettings()),
                host = host.also { it.onHome = shownApps.onHome.map { app -> app.key } },
                look = look,
                insets = insets,
                shift = placeAt(now.hour * 60 + now.minute),
                turnsPages = options?.turnsPages ?: true,
                hasIsland = hasIsland,
                sheet = sheet
            )
            if (hasIsland && (look != HubLook.DARK || island.timer != null)) HubIsland(
                island, rememberCover(hub, island.media), camera = camera, actions = host, isFaint = look == HubLook.DARK,
                isCovered = view.phase != AssistantPhase.HIDDEN
            )
        }
    }

    private val host by lazy { Host() }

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

        /** There is no official way, but launchers have always done it like this. */
        @SuppressLint("PrivateApi", "WrongConstant")
        override fun notifications() {
            runCatching {
                Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel")
                    .invoke(getSystemService("statusbar"))
            }.onFailure { Timber.w(it, "Can't open the notifications") }
        }
    }

    private fun change(how: HubSettings.() -> HubSettings) {
        lifecycleScope.launch { settings.update { it.how() } }
    }

    @Composable
    private fun rememberOptions(now: HubSettings): List<HubOption> {
        val isHome = remember(sheet.isMenuOpen) { isHomeApp() }
        val seesSongs = remember(sheet.isMenuOpen) { phone.isAllowed() }
        val lack = remember(sheet.isMenuOpen) { alwaysOnLack() }
        return remember(now, isHome, seesSongs, lack) {
            listOf(
                HubOption("Keep the screen on", "It only gets darker when nobody is near", now.staysOn) {
                    change { copy(staysOn = !staysOn) }
                },
                if (lack == null) HubOption("Always-on display", "Thin lines on black when you turn the screen off", now.isAlwaysOn) {
                    change { copy(isAlwaysOn = !isAlwaysOn) }
                } else HubOption("Always-on display", lack.note, false) {
                    change { copy(isAlwaysOn = true) }
                    sheet.isMenuOpen = false
                    lack.open(this)
                },
                HubOption("Dynamic island", "Songs, timers and the charger around the camera", now.showsIsland) {
                    change { copy(showsIsland = !showsIsland) }
                },
                HubOption("Music on this phone", "Shows its songs in the island too", seesSongs) {
                    sheet.isMenuOpen = false
                    phone.openPermission()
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

    private fun setScreen(isFaint: Boolean, staysOn: Boolean) {
        if (staysOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = if (isFaint) FAINT else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    /** The status bar takes all touches where the island is, so there is only one of them. */
    private fun showBars(isShown: Boolean, hasIsland: Boolean) = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        isAppearanceLightStatusBars = false
        isAppearanceLightNavigationBars = false
        if (isShown) show(WindowInsetsCompat.Type.navigationBars()) else hide(WindowInsetsCompat.Type.navigationBars())
        if (isShown && !hasIsland) show(WindowInsetsCompat.Type.statusBars()) else hide(WindowInsetsCompat.Type.statusBars())
    }
}
