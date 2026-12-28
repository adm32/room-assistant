package com.example.ava.hub

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.ava.diagnostics.LastProblem
import com.example.ava.hub.ui.AlwaysOnScreen
import com.example.ava.hub.ui.AssistantDrop
import com.example.ava.hub.ui.HubIsland
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.ISLAND_AT_REST
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import com.example.ava.permissions.SystemSetting
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val EXTRA_WAKE = "wake"

/** Pressing the power button again within this time turns the screen off for good. */
private val OFF_WITHIN = 2.seconds
private val LIGHT_SETTLES = 1.5.seconds
private val WAKES_WITHIN = 1.seconds
private val UNLOCKS_WITHIN = 3.seconds
private val LOOKS_EVERY = 30.milliseconds

/** While the screen turns off and on again, Android also stops what it shows for a moment. */
private val STAYS_BEHIND_FOR = 1.5.seconds

/** A phone that hasn't opened it by then won't. */
private val OPENS_WITHIN = 5.seconds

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
 * What happens when the screen was turned off. If the always-on display has been [openFor] some time,
 * the button was pressed again: that shows everything, or nothing if it was pressed twice.
 */
internal fun afterScreenOff(openFor: Duration?, isWanted: Boolean) = when {
    openFor != null -> if (openFor > OFF_WITHIN) AfterOff.SHOW_ALL else AfterOff.STAY_OFF
    isWanted -> AfterOff.SHOW_LINES
    else -> AfterOff.STAY_OFF
}

/** As dark as the screen can be. */
internal const val FAINT = 0.01f

/** How bright the thin lines have to be in a room this bright. */
internal fun brightnessFor(lux: Float) = when {
    lux < 2 -> FAINT
    lux < 15 -> 0.04f
    lux < 80 -> 0.1f
    lux < 400 -> 0.2f
    lux < 2000 -> 0.4f
    else -> 0.8f
}

/**
 * Opens the always-on display when the screen is turned off. Android only lets its own apps draw while
 * the screen sleeps, so it is turned on again at once, with thin lines on black.
 */
class AlwaysOn(
    private val context: Context,
    private val settings: HubSettingsStore,
    private val lastProblem: LastProblem
) {
    /** Has to run on the main thread. */
    suspend fun run() = coroutineScope {
        screenOffs().collect {
            val before = timesOpened
            if (onScreenOff()) launch {
                delay(OPENS_WITHIN)
                // Android and Xiaomi don't say so when they keep an app from opening
                if (timesOpened == before) lastProblem.record(
                    "The phone didn't open the always-on display" + context.alwaysOnLack()?.let { lack -> ", missing: $lack" }.orEmpty()
                )
            }
        }
    }

    private fun screenOffs() = callbackFlow<Unit> {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { context.unregisterReceiver(receiver) }
    }

    /** Returns whether the always-on display should open now. */
    private suspend fun onScreenOff(): Boolean {
        val openFor = openedAt?.let { (SystemClock.elapsedRealtime() - it).milliseconds }
        openedAt = null
        val isWanted = settings.isAlwaysOn.get() && context.isHomeApp() && context.batteries().first().canStayOn
        val next = afterScreenOff(openFor, isWanted)
        Timber.d("The screen was turned off: $next")
        if (next != AfterOff.STAY_OFF) open(isWaking = next == AfterOff.SHOW_ALL)
        return next == AfterOff.SHOW_LINES
    }

    private fun open(isWaking: Boolean) {
        val intent = Intent(context, AlwaysOnActivity::class.java).putExtra(EXTRA_WAKE, isWaking).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
        runCatching { context.startActivity(intent) }.onFailure { Timber.w(it, "Can't open the always-on display") }
    }

    companion object {
        /** Since when it is what the screen shows, null if it isn't. */
        internal var openedAt: Long? = null
        internal var timesOpened = 0
    }
}

/** The home screen as thin lines while the screen is off. A tap or the power button turns it on. */
@AndroidEntryPoint
class AlwaysOnActivity : ComponentActivity() {
    @Inject
    lateinit var hub: Hub

    @Inject
    lateinit var apps: HubApps

    @Inject
    lateinit var settings: HubSettingsStore

    private val isWaking get() = intent.getBooleanExtra(EXTRA_WAKE, false)
    private var isLeaving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION") // The new way needs Android 8.1
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        enableEdgeToEdge()
        window.attributes = window.attributes.beSmooth(this).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        if (isWaking) return
        AlwaysOn.openedAt = SystemClock.elapsedRealtime()
        AlwaysOn.timesOpened++
        hub.start()
        apps.start()
        setContent {
            CompositionLocalProvider(LocalHubFonts provides hubFonts, LocalLightMaker provides androidLight) { Content() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isWaking) leave()
    }

    override fun onStop() {
        super.onStop()
        lifecycleScope.launch {
            delay(STAYS_BEHIND_FOR)
            // something else came in front, like a call; when the screen turns off AlwaysOn decides
            val isBehind = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (isBehind && getSystemService(PowerManager::class.java).isInteractive && !isFinishing) {
                AlwaysOn.openedAt = null
                finish()
            }
        }
    }

    /** Only a short tap counts, not what happens in a pocket. */
    private val taps by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(event: MotionEvent): Boolean {
                leave()
                return true
            }
        })
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        taps.onTouchEvent(event)
        return true
    }

    /** Back to what was open before. A phone with a code still asks for it. */
    private fun leave() {
        if (isLeaving) return
        isLeaving = true
        AlwaysOn.openedAt = null
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        lifecycleScope.launch {
            // the screen stays off if this ends before it is on
            withTimeoutOrNull(WAKES_WITHIN) { while (!power.isInteractive) delay(LOOKS_EVERY) }
            if (keyguard.isKeyguardLocked && !keyguard.isKeyguardSecure) {
                val answer = CompletableDeferred<Unit>()
                keyguard.requestDismissKeyguard(this@AlwaysOnActivity, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissError() = finished()
                    override fun onDismissSucceeded() = finished()
                    override fun onDismissCancelled() = finished()
                    private fun finished() {
                        answer.complete(Unit)
                    }
                })
                // not every phone gives an answer
                withTimeoutOrNull(UNLOCKS_WITHIN) {
                    while (keyguard.isKeyguardLocked && !answer.isCompleted) delay(LOOKS_EVERY)
                }
            }
            finish()
        }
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
        val light by remember { roomLight() }.collectAsState(null)
        val shownApps = rememberApps(state, installed, options?.apps)
        val minute = now.hour * 60 + now.minute
        // a film or the night: as dark as possible
        val hasOnlyClock = state.isBusy || options?.isDarkAtNight ?: true && isNight(now.hour)

        LifecycleResumeEffect(hasOnlyClock) {
            hub.show(this@AlwaysOnActivity, if (hasOnlyClock) HubLook.DARK else HubLook.OUTLINE)
            onPauseOrDispose { hub.show(this@AlwaysOnActivity, null) }
        }
        val brightness = when {
            view.phase != AssistantPhase.HIDDEN -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            hasOnlyClock -> FAINT
            else -> light ?: brightnessFor(20f)
        }
        LaunchedEffect(brightness) {
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
        LaunchedEffect(battery?.canStayOn) { keepOn(battery?.canStayOn ?: true) }

        val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).asPaddingValues()
        val camera = rememberCamera()
        AssistantDrop(view, { hub.level }, camera = camera, rest = if (hasIsland) ISLAND_AT_REST else null, colors = { hub.glow }) {
            val cover = rememberCover(hub, state.media)
            AlwaysOnScreen(
                state = state.withPhone(battery, this),
                time = now.toHubTime(temperature),
                apps = shownApps.onHome,
                cover = cover,
                insets = insets,
                shift = placeAt(minute),
                page = if (options?.turnsPages ?: true) minute else 0,
                hasIsland = hasIsland,
                hasOnlyClock = hasOnlyClock
            )
            if (hasIsland && (!hasOnlyClock || island.timer != null)) HubIsland(
                island, rememberCover(hub, island.media), camera = camera, isFaint = true, isCovered = view.phase != AssistantPhase.HIDDEN
            )
        }
    }

    private fun keepOn(isKept: Boolean) {
        if (isKept) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else {
            // it turns off by itself now, and that isn't the button
            AlwaysOn.openedAt = null
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /** How bright the screen should be for the light in the room, null without a sensor. */
    @OptIn(FlowPreview::class)
    private fun roomLight(): Flow<Float> = callbackFlow {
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
    }.map { brightnessFor(it) }.distinctUntilChanged().debounce(LIGHT_SETTLES)
}
