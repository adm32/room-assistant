package com.example.ava.hub

import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.ava.hub.ui.KeyHands
import com.example.ava.hub.ui.LocalHubFonts
import com.example.ava.hub.ui.LocalLightMaker
import com.example.ava.hub.ui.MouseHands
import com.example.ava.hub.ui.MouseHost
import com.example.ava.hub.ui.MouseMemory
import com.example.ava.hub.ui.MouseScreen
import com.example.ava.hub.ui.PcWindow
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/** While a finger moves over a setting it isn't written each time, in milliseconds. */
private const val WRITES_AFTER = 300L

/** This phone as the trackpad and keyboard of the computer at home, see [PcMouse]. An app of its own among the others. */
@AndroidEntryPoint
class MouseActivity : ComponentActivity() {
    @Inject
    lateinit var hub: Hub

    @Inject
    lateinit var settings: HubSettingsStore

    private val memory = MouseMemory()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.attributes = window.attributes.beSmooth(this).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hub.start()
        setContent {
            CompositionLocalProvider(LocalHubFonts provides hubFonts, LocalLightMaker provides androidLight) { Content() }
        }
    }

    override fun onStart() {
        super.onStart()
        hub.mouse.open()
    }

    override fun onStop() {
        super.onStop()
        hub.mouse.close()
    }

    /** Touches come as soon as the screen notices them, not only once for each picture. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            window.decorView.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER)
        return super.dispatchTouchEvent(event)
    }

    /** Without the bar at the bottom, the edges of the screen belong to the trackpad and not to the back gesture. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            hide(WindowInsetsCompat.Type.systemBars())
        } else hub.mouse.letGo()
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Content() {
        val view by hub.mouse.view.collectAsStateWithLifecycle()
        val news by hub.state.collectAsStateWithLifecycle()
        val saved by settings.getFlow().collectAsStateWithLifecycle(null)
        var changed by remember { mutableStateOf<MouseOptions?>(null) }
        val host = remember { Host(hub.mouse) { changed = it } }
        val options = changed ?: saved?.mouse ?: MouseOptions()
        LaunchedEffect(changed) {
            val new = changed ?: return@LaunchedEffect
            delay(WRITES_AFTER)
            settings.mouse.set(new)
        }
        val isTyping = WindowInsets.isImeVisible
        // the phone's back gesture hides its keyboard first, and then nothing is left to type with
        var wasTyping by remember { mutableStateOf(false) }
        LaunchedEffect(isTyping) {
            if (wasTyping && !isTyping) memory.panel = null
            wasTyping = isTyping
        }
        BackHandler(enabled = memory.isAnyOpen) { memory.back() }
        Box(Modifier.systemGestureExclusion()) {
            MouseScreen(
                view = view,
                options = options,
                wallpaper = rememberWallpaper(hub),
                media = news.media,
                cover = rememberCover(hub, news.media),
                canTurnOn = news.starts.isNotEmpty(),
                host = host,
                insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).union(WindowInsets.ime)
                    .add(WindowInsets(top = 6.dp, bottom = 10.dp)).asPaddingValues(),
                isTyping = isTyping,
                memory = memory
            )
        }
    }

    private class Host(private val mouse: PcMouse, private val onChange: (MouseOptions) -> Unit) :
        MouseHost, MouseHands by mouse, KeyHands by mouse {
        override fun button(button: Int, isDown: Boolean) = mouse.button(button, isDown)
        override fun volume(level: Int) = mouse.volume(level)
        override fun again() = mouse.again()
        override fun trust() = mouse.trust()
        override fun turnOn() = mouse.turnOnPc()
        override fun change(options: MouseOptions) = onChange(options)
        override suspend fun front(): PcWindow? = mouse.front()
        override fun close(window: PcWindow, force: Boolean) = mouse.close(window, force)
    }
}
