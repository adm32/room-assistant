package com.example.ava.hub

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.example.ava.MainActivity
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.HubOption
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import com.example.ava.hub.ui.swing
import com.example.ava.notifications.cancelNotListeningNotification
import com.example.ava.services.EXTRA_START_SATELLITE
import com.example.ava.services.wasAppOpened
import com.example.ava.ui.services.ServiceViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val DIM_AFTER = 10.minutes

/** The always-on display goes away this quickly, in milliseconds. */
private const val HANDS_OVER_WITHIN = 2500L
private val DARK_AFTER = 30.seconds

/** How the screen looks after nobody has touched it for a while. */
internal fun lookAfter(idle: kotlin.time.Duration, hour: Int, isBusy: Boolean, isDarkAtNight: Boolean) = when {
    idle < DARK_AFTER -> HubLook.NORMAL
    isBusy || isDarkAtNight && isNight(hour) -> HubLook.DARK
    // a bright screen would be in the way of sleep
    isNight(hour) -> HubLook.OUTLINE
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

    @Inject
    lateinit var alwaysOn: AlwaysOn

    private val serviceViewModel: ServiceViewModel by viewModels()
    private val sheet get() = hub.sheet

    /** Changes with every touch, so nothing may be composed again for it. */
    private var touchedAt = SystemClock.elapsedRealtime()
    private var look by mutableStateOf(HubLook.NORMAL)
    private var isWaking = false

    /** How far somebody has come back to the home screen, from 0 to 1. */
    private var arrival by mutableFloatStateOf(0f)
    private var arrivals by mutableIntStateOf(0)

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
        alwaysOn.start()
        setContent {
            CompositionLocalProvider(LocalHubFonts provides hubFonts, LocalLightMaker provides androidLight) { Content() }
        }
    }

    override fun onStart() {
        super.onStart()
        wake()
        // it looks the same as what the always-on display has just turned into
        if (AlwaysOn.leftAt.let { it != null && SystemClock.elapsedRealtime() - it < HANDS_OVER_WITHIN }) arrival = 1f
        else arrivals++
        lifecycleScope.launch { hub.showWallpaperEverywhere() }
    }

    override fun onResume() {
        super.onResume()
        hub.isHomeInFront = true
    }

    override fun onPause() {
        super.onPause()
        // when the screen is turned off, this is still what was in front
        if (getSystemService(PowerManager::class.java).isInteractive) hub.isHomeInFront = false
    }

    override fun onStop() {
        super.onStop()
        arrival = 0f
    }

    private fun wake() {
        touchedAt = SystemClock.elapsedRealtime()
        look = HubLook.NORMAL
    }

    /** The home button was pressed. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sheet.close()
    }

    /** The first touch on a dark screen only wakes it up. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isWaking = !look.isLit
        wake()
        return isWaking || super.dispatchTouchEvent(event)
    }

    @Composable
    private fun Content() {
        val news = hub.state.collectAsStateWithLifecycle()
        val view by hub.assistant.collectAsStateWithLifecycle()
        val options by settings.getFlow().collectAsStateWithLifecycle(null)
        val now by rememberTime()
        val battery = remember { batteries() }.collectAsState(null)
        val isBusy by remember { derivedStateOf { news.value.isBusy } }
        val canStayOn by remember { derivedStateOf { battery.value?.canStayOn ?: true } }
        val timer by remember { hub.island.map { it.timer?.isRinging == true }.distinctUntilChanged() }.collectAsState(false)

        LaunchedEffect(view.phase) {
            // a film or the night stays dark, there only the assistant shines
            if (view.phase != AssistantPhase.HIDDEN && look.isLit) wake()
        }
        LaunchedEffect(timer) { if (timer) wake() }
        LaunchedEffect(now.hour, isBusy, options?.isDarkAtNight) {
            while (true) {
                val idle = (SystemClock.elapsedRealtime() - touchedAt).milliseconds
                look = lookAfter(idle, now.hour, isBusy, options?.isDarkAtNight ?: false)
                delay(if (idle < DARK_AFTER) DARK_AFTER - idle else 10.seconds)
            }
        }
        val brightness = rememberBrightness(if (view.phase == AssistantPhase.HIDDEN) look else HubLook.NORMAL)
        val staysOn = options?.staysOn ?: true && canStayOn
        LaunchedEffect(brightness, staysOn) { setScreen(brightness, staysOn) }
        LaunchedEffect(arrivals) {
            if (arrivals > 0 && arrival < 1f) animate(arrival, 1f, animationSpec = swing(0.5f, 0.86f, 0.001f)) { value, _ -> arrival = value }
        }
        val hasIsland by hub.showsIsland.collectAsStateWithLifecycle()
        LaunchedEffect(look, hasIsland) { showBars(look == HubLook.NORMAL, hasIsland) }
        LifecycleResumeEffect(look) {
            hub.show(this@HubActivity, look)
            onPauseOrDispose { hub.show(this@HubActivity, null) }
        }
        BackHandler(enabled = hub.sheet.isAnyOpen || isHomeApp()) { hub.sheet.back() }

        HubView(
            hub, apps, options, news, battery, now, look, host, rememberOptions(options ?: HubSettings()), arrival = { arrival }
        )
    }

    private val host by lazy { AppHost(this, hub, apps, settings) }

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
                HubOption("Night clock", "Only a faint clock instead of the lines from 23:00 to 7:00", now.isDarkAtNight) {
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

    private fun setScreen(brightness: Float, staysOn: Boolean) {
        if (staysOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (window.attributes.screenBrightness != brightness)
            window.attributes = window.attributes.apply { screenBrightness = brightness }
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
