package com.example.ava.hub

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.ava.hub.ui.HubApp
import com.example.ava.hub.ui.HubHost
import com.example.ava.hub.ui.HubLock
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val WAKES_WITHIN = 1.seconds
private val UNLOCKS_WITHIN = 3.seconds

/** Somebody has to type a code. */
private val CODE_WITHIN = 2.minutes
private val LOOKS_EVERY = 16.milliseconds

/** The home screen comes up this long, in milliseconds, before the real one takes its place. */
private const val LIGHTS_UP_FOR = 650L

/** A locked phone goes back to the lines when nobody touches it, in milliseconds. */
private const val LOCKED_STAYS = 15_000L

/** While the screen turns off and on again, Android also stops what it shows for a moment. */
private val STAYS_BEHIND_FOR = 1.5.seconds

/**
 * The home screen as thin lines while the screen is off. A tap or the power button turns the lines into
 * the home screen, in the same places. If the phone has a code, it stays the lock screen until that is typed.
 */
@AndroidEntryPoint
class AlwaysOnActivity : ComponentActivity() {
    @Inject
    lateinit var hub: Hub

    @Inject
    lateinit var apps: HubApps

    @Inject
    lateinit var settings: HubSettingsStore

    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }

    /** Whether everything is shown instead of the lines. */
    private var isLit by mutableStateOf(false)
    private var lock by mutableStateOf<HubLock?>(null)
    private var litAt = 0L
    private var touchedAt = 0L
    private var isTouched = false
    private var isLeaving = false

    /** The touch that lights it up does nothing else. */
    private var isWaking = false

    /** What was tapped while the phone was locked. */
    private var afterwards: (() -> Unit)? = null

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
        AlwaysOn.timesOpened++
        if (!intent.getBooleanExtra(AlwaysOn.EXTRA_WAKE, false)) AlwaysOn.linesSince = SystemClock.elapsedRealtime()
        ContextCompat.registerReceiver(this, unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED)
        hub.start()
        apps.start()
        setContent {
            CompositionLocalProvider(LocalHubFonts provides hubFonts, LocalLightMaker provides androidLight) { Content() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (AlwaysOn.isOff || intent.getBooleanExtra(AlwaysOn.EXTRA_WAKE, false)) light()
    }

    override fun onStop() {
        super.onStop()
        lifecycleScope.launch {
            delay(STAYS_BEHIND_FOR)
            // something else came in front, like a call; when the screen turns off AlwaysOn decides
            val isBehind = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (isBehind && power.isInteractive && !isFinishing) {
                AlwaysOn.linesSince = null
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(unlocked)
    }

    /** A fingerprint opens the phone without asking here. A phone without a lock says this all the time. */
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!keyguard.isKeyguardSecure) return
            if (isLit) leave() else light()
        }
    }

    /** Only a short tap or a swipe up counts, not what happens in a pocket. */
    private val taps by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(event: MotionEvent): Boolean {
                light()
                return true
            }

            override fun onFling(from: MotionEvent?, to: MotionEvent, speedX: Float, speedY: Float): Boolean {
                if (speedY < -kotlin.math.abs(speedX)) light()
                return true
            }
        })
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touchedAt = SystemClock.elapsedRealtime()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isTouched = true
                isWaking = !isLit
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isTouched = false
        }
        return if (isWaking) taps.onTouchEvent(event) || true else super.dispatchTouchEvent(event)
    }

    /** Shows everything, and opens the phone if it has no code. */
    private fun light() {
        if (isLit) return
        isLit = true
        litAt = SystemClock.elapsedRealtime()
        touchedAt = litAt
        AlwaysOn.linesSince = null
        AlwaysOn.isOff = false
        lifecycleScope.launch {
            // the screen stays off if this ends before it is on
            withTimeoutOrNull(WAKES_WITHIN) { while (!power.isInteractive) delay(LOOKS_EVERY) }
            litAt = SystemClock.elapsedRealtime()
            if (keyguard.isKeyguardLocked && keyguard.isDeviceLocked) lock = HubLock(::unlock) else leave()
        }
    }

    private fun darken() {
        lock = null
        isLit = false
        hub.sheet.close()
        AlwaysOn.linesSince = SystemClock.elapsedRealtime()
    }

    private fun unlock() {
        lifecycleScope.launch {
            if (askToOpen(CODE_WITHIN)) return@launch leave()
            afterwards = null
            touchedAt = SystemClock.elapsedRealtime()
            lock?.stay()
        }
    }

    /** Returns whether the phone is open now. */
    private suspend fun askToOpen(time: kotlin.time.Duration): Boolean {
        val answer = CompletableDeferred<Unit>()
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissError() = finished()
            override fun onDismissSucceeded() = finished()
            override fun onDismissCancelled() = finished()
            private fun finished() {
                answer.complete(Unit)
            }
        })
        // not every phone gives an answer
        withTimeoutOrNull(time) { while (keyguard.isKeyguardLocked && !answer.isCompleted) delay(LOOKS_EVERY) }
        return !keyguard.isKeyguardLocked
    }

    /** What was open before comes back. If that is the home screen, nobody should notice. */
    private fun leave() {
        if (isLeaving) return
        isLeaving = true
        lifecycleScope.launch {
            if (keyguard.isKeyguardLocked) askToOpen(UNLOCKS_WITHIN)
            if (AlwaysOn.isAboveHome) while (isTouched || SystemClock.elapsedRealtime() - litAt < LIGHTS_UP_FOR) delay(LOOKS_EVERY)
            AlwaysOn.leftAt = SystemClock.elapsedRealtime()
            afterwards?.invoke()
            finish()
            val fades = if (AlwaysOn.isAboveHome) 0 else android.R.anim.fade_out
            @Suppress("DEPRECATION") // The new way needs Android 14
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) overridePendingTransition(0, fades)
            else overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, fades)
        }
    }

    private val host by lazy {
        val home = AppHost(this, hub, apps, settings)
        object : HubHost by home {
            override fun launch(app: HubApp, from: Rect) {
                afterwards = { home.launch(app, from) }
                lock?.open()
            }

            override fun notifications() = Unit
        }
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
        val look = when {
            // another app comes back, the home screen has nothing to do with that
            isLit && (lock != null || AlwaysOn.isAboveHome) -> HubLook.NORMAL
            // a film or the night: as dark as possible
            isBusy || options?.isDarkAtNight ?: false && isNight(now.hour) -> HubLook.DARK
            else -> HubLook.OUTLINE
        }

        LifecycleResumeEffect(look) {
            hub.show(this@AlwaysOnActivity, look)
            onPauseOrDispose { hub.show(this@AlwaysOnActivity, null) }
        }
        val brightness = rememberBrightness(if (isLit || view.phase != AssistantPhase.HIDDEN) HubLook.NORMAL else look)
        LaunchedEffect(brightness) {
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
        LaunchedEffect(canStayOn) { keepOn(canStayOn) }
        LaunchedEffect(lock) {
            val lock = lock ?: return@LaunchedEffect
            while (true) {
                delay(1.seconds)
                val isStill = !isTouched && SystemClock.elapsedRealtime() - touchedAt > LOCKED_STAYS
                if (isStill && !lock.isOpening && hub.assistant.value.phase == AssistantPhase.HIDDEN) darken()
            }
        }
        BackHandler { if (isLit) hub.sheet.back() }

        HubView(hub, apps, options, news, battery, now, look, host, startsDark = true, lock = lock)
    }

    private fun keepOn(isKept: Boolean) {
        if (isKept) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else {
            // it turns off by itself now, and that isn't the button
            AlwaysOn.linesSince = null
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
