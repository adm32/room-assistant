package com.example.ava.hub

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.ava.hub.ui.AssistantDrop
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import timber.log.Timber
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/** As much as the longest answer needs. Other apps can't be touched there meanwhile. */
private const val HEIGHT_DP = 330

/** Until everything is back in the camera. */
private val CLOSES_WITHIN = 700.milliseconds

/** Shows the assistant on top of other apps while it is talked to. */
class AssistantOverlay(
    private val context: Context, private val hub: Hub, private val settings: HubSettingsStore
) {
    private class Owner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry get() = saved.savedStateRegistry

        fun start() {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private class Shown(val view: ComposeView, val owner: Owner)

    private val windows = context.getSystemService(WindowManager::class.java)
    private var shown: Shown? = null
    private var view by mutableStateOf(AssistantView())

    /** Has to run on the main thread. */
    suspend fun run() {
        try {
            combine(hub.assistant, hub.isInFront, settings.showsAssistant) { view, isHubInFront, isWanted ->
                if (isWanted && !isHubInFront) view else AssistantView()
            }.collectLatest {
                if (it.phase != AssistantPhase.HIDDEN) {
                    if (shown == null) open()
                    view = it
                } else if (shown != null) {
                    view = it
                    delay(if (hub.isInFront.value) 0.milliseconds else CLOSES_WITHIN)
                    close()
                }
            }
        } finally {
            close()
        }
    }

    @SuppressLint("InlinedApi")
    private fun open() {
        if (!Settings.canDrawOverlays(context)) return
        val density = context.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, (HEIGHT_DP * density).roundToInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP
            title = "Assistant"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val owner = Owner()
        val content = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                CompositionLocalProvider(LocalHubFonts provides hubFonts, LocalLightMaker provides androidLight) {
                    // it starts hidden, so that it can grow out of the camera
                    var now by remember { mutableStateOf(AssistantView()) }
                    LaunchedEffect(view) { now = view }
                    val here = LocalDensity.current
                    val camera = cameraOf(windows.defaultDisplayCutout())
                    AssistantDrop(
                        now, { hub.level },
                        camera = camera?.let { with(here) { DpOffset(it.x.toDp(), it.y.toDp()) } }
                    )
                }
            }
        }
        owner.start()
        view = AssistantView()
        runCatching { windows.addView(content, params) }
            .onSuccess { shown = Shown(content, owner) }
            .onFailure {
                Timber.w(it, "Can't show the assistant on top of other apps")
                owner.stop()
            }
    }

    private fun close() {
        val old = shown ?: return
        shown = null
        runCatching { windows.removeView(old.view) }.onFailure { Timber.w(it, "Can't remove the assistant") }
        old.owner.stop()
    }
}
