package com.example.ava.hub

import android.app.Activity
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.ava.hub.ui.AssistantDrop
import com.example.ava.hub.ui.HubActions
import com.example.ava.hub.ui.HubApp
import com.example.ava.hub.ui.HubHost
import com.example.ava.hub.ui.HubIsland
import com.example.ava.hub.ui.HubLock
import com.example.ava.hub.ui.HubLook
import com.example.ava.hub.ui.HubOption
import com.example.ava.hub.ui.HubScreen
import com.example.ava.hub.ui.ISLAND_AT_REST
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.LocalDateTime

/** The home screen with the assistant and the island, the same for the real one and the always-on display. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Activity.HubView(
    hub: Hub, apps: HubApps, settings: HubSettings?, news: State<HubState>, battery: State<Battery?>, now: LocalDateTime,
    look: HubLook, host: HubHost, options: List<HubOption> = emptyList(), arrival: () -> Float = { 1f }, startsDark: Boolean = false,
    lock: HubLock? = null
) {
    val temperature by hub.temperature.collectAsStateWithLifecycle()
    val view by hub.assistant.collectAsStateWithLifecycle()
    val island by hub.island.collectAsStateWithLifecycle()
    val hasIsland by hub.showsIsland.collectAsStateWithLifecycle()
    val installed by apps.all.collectAsStateWithLifecycle()
    // the computer tells something new every few seconds, that is only for the widget that shows it
    val state = remember { derivedStateOf { news.value.withPhone(battery.value, this) } }
    val media by remember { derivedStateOf { news.value.media } }
    val shown = rememberApps(news, installed, settings?.apps)
    SideEffect { hub.onHome = shown.onHome.map { it.key } }
    val camera = rememberCamera()
    val around = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).asPaddingValues()
    if (!startsDark) SideEffect {
        hub.memory.insets = PaddingValues(top = around.calculateTopPadding(), bottom = around.calculateBottomPadding())
    }
    AssistantDrop(view, { hub.level }, camera = camera, rest = if (hasIsland) ISLAND_AT_REST else null, colors = { hub.glow }) {
        HubScreen(
            state = state,
            time = remember(now, temperature) { now.toHubTime(temperature) },
            wallpaper = rememberWallpaper(hub),
            cover = rememberCover(hub, media),
            apps = shown.onHome,
            allApps = shown.all,
            options = options,
            host = host,
            look = look,
            insets = if (startsDark) hub.memory.insets ?: around else around,
            shift = placeAt(now.hour * 60 + now.minute),
            memory = hub.memory,
            turnsPages = settings?.turnsPages ?: false,
            hasIsland = hasIsland,
            sheet = hub.sheet,
            arrival = arrival,
            startsDark = startsDark,
            lock = lock
        )
        if (hasIsland && (look != HubLook.DARK || island.timer != null)) HubIsland(
            island, rememberCover(hub, island.media), camera = camera, actions = host, isFaint = !look.isLit,
            isCovered = view.phase != AssistantPhase.HIDDEN
        )
    }
}

/** What can be done on the home screen of this [activity]. */
internal class AppHost(
    private val activity: ComponentActivity, private val hub: Hub, private val apps: HubApps, private val settings: HubSettingsStore
) : HubHost, HubActions by hub {
    override fun open(url: String) {
        val uri = url.toUri()
        if (uri.scheme != "http" && uri.scheme != "https") return
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Timber.w(it, "Can't open the page") }
    }

    override fun launch(app: HubApp, from: Rect) =
        if (app.key.startsWith(LINK)) open(app.key.removePrefix(LINK)) else apps.launch(app, activity.window.decorView, from)

    override fun shortcuts(app: HubApp) = if (app.key.startsWith(LINK)) emptyList() else apps.shortcuts(app)

    override fun about(app: HubApp) {
        if (!app.key.startsWith(LINK)) apps.about(app)
    }

    override fun place(app: HubApp, isOnHome: Boolean) {
        val new = if (isOnHome) hub.onHome + app.key else hub.onHome - app.key
        activity.lifecycleScope.launch { settings.update { it.copy(apps = new) } }
    }

    override fun notifications() = activity.openNotifications()
}
