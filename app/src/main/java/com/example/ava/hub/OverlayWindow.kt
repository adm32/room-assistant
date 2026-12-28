package com.example.ava.hub

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import timber.log.Timber
import kotlin.math.roundToInt

/**
 * A window at the top of the screen, above other apps. It can't be touched. With [isOnlyWithBars] it
 * hides while an app fills the whole screen, for example with a film.
 */
internal class OverlayWindow(
    private val context: Context, private val title: String, private val width: Dp?, private val height: Dp,
    private val isOnlyWithBars: Boolean = false, private val content: @Composable (camera: DpOffset?) -> Unit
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

    /** Says when the bars come and go. A listener wouldn't do, because Compose sets its own on the view it is in. */
    private class Frame(context: Context, private val onInsets: (WindowInsets) -> Unit) : FrameLayout(context) {
        override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
            onInsets(insets)
            return super.dispatchApplyWindowInsets(insets)
        }
    }

    private class Shown(val view: View, val params: WindowManager.LayoutParams, val owner: Owner)

    private val windows = context.getSystemService(WindowManager::class.java)
    private var shown: Shown? = null
    val isOpen get() = shown != null

    @SuppressLint("InlinedApi")
    fun open() {
        if (isOpen || !Settings.canDrawOverlays(context)) return
        val density = context.resources.displayMetrics.density
        val params = WindowManager.LayoutParams(
            width?.let { (it.value * density).roundToInt() } ?: WindowManager.LayoutParams.MATCH_PARENT,
            (height.value * density).roundToInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).beSmooth(context).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            title = this@OverlayWindow.title
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val owner = Owner()
        val view = Frame(context) { insets ->
            val isFilled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    !insets.isVisible(WindowInsets.Type.statusBars())
            val screen = context.resources.displayMetrics
            if (isOnlyWithBars) hide(isFilled || screen.widthPixels > screen.heightPixels)
        }
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)
        view.addView(ComposeView(context).apply {
            setContent {
                CompositionLocalProvider(LocalHubFonts provides hubFonts, LocalLightMaker provides androidLight) {
                    val density = LocalDensity.current
                    content(remember { cameraOf(windows.defaultDisplayCutout()) }?.let {
                        with(density) { DpOffset(it.x.toDp(), it.y.toDp()) }
                    })
                }
            }
        })
        owner.start()
        runCatching { windows.addView(view, params) }
            .onSuccess { shown = Shown(view, params, owner) }
            .onFailure {
                Timber.w(it, "Can't show $title on top of other apps")
                owner.stop()
            }
    }

    /** Touches go through a window that can't be seen at all. */
    private fun hide(isHidden: Boolean) {
        val now = shown ?: return
        val alpha = if (isHidden) 0f else 1f
        if (now.params.alpha == alpha) return
        now.params.alpha = alpha
        now.view.post {
            if (shown === now) runCatching { windows.updateViewLayout(now.view, now.params) }
                .onFailure { Timber.w(it, "Can't hide $title") }
        }
    }

    fun close() {
        val old = shown ?: return
        shown = null
        runCatching { windows.removeView(old.view) }.onFailure { Timber.w(it, "Can't remove $title") }
        old.owner.stop()
    }
}
