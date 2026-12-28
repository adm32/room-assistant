package com.example.ava.hub

import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ava.hub.ui.AssistantDrop
import com.example.ava.hub.ui.HubIsland
import com.example.ava.hub.ui.ISLAND_AT_REST
import com.example.ava.hub.ui.ISLAND_WIDTH
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration.Companion.milliseconds

/** As much as the longest answer needs. Other apps can't be touched there meanwhile. */
private val HEIGHT = 330.dp

/** The island ends just below the status bar, which is above it. */
private val ISLAND_HEIGHT = 48.dp

/** Until everything is back in the camera. */
private val CLOSES_WITHIN = 700.milliseconds
private val COMES_AFTER = 250.milliseconds

/** Shows the assistant on top of other apps while it is talked to. */
class AssistantOverlay(context: Context, private val hub: Hub, private val settings: HubSettingsStore) {
    private var view by mutableStateOf(AssistantView())
    private val window = OverlayWindow(context, "Assistant", null, HEIGHT) { camera ->
        // it starts hidden, so that it can grow out of the camera
        var now by remember { mutableStateOf(AssistantView()) }
        LaunchedEffect(view) { now = view }
        val hasIsland by hub.showsIsland.collectAsStateWithLifecycle()
        AssistantDrop(now, { hub.level }, camera = camera, rest = if (hasIsland) ISLAND_AT_REST else null, colors = { hub.glow })
    }

    /** Has to run on the main thread. */
    suspend fun run() {
        try {
            combine(hub.assistant, hub.look, hub.isStarted, settings.showsAssistant) { view, look, isUsed, isWanted ->
                if (isUsed && isWanted && look == null) view else AssistantView()
            }.collectLatest {
                if (it.phase != AssistantPhase.HIDDEN) {
                    if (!window.isOpen) {
                        view = AssistantView()
                        window.open()
                    }
                    view = it
                } else if (window.isOpen) {
                    view = it
                    delay(if (hub.look.value != null) 0.milliseconds else CLOSES_WITHIN)
                    window.close()
                }
            }
        } finally {
            window.close()
        }
    }
}

/** Shows the island on top of other apps, except when one fills the whole screen. */
class IslandOverlay(context: Context, private val hub: Hub, private val settings: HubSettingsStore) {
    private val window = OverlayWindow(context, "Island", ISLAND_WIDTH, ISLAND_HEIGHT, isOnlyWithBars = true) { camera ->
        val island by hub.island.collectAsStateWithLifecycle()
        val view by hub.assistant.collectAsStateWithLifecycle()
        val showsAssistant by settings.showsAssistant.collectAsStateWithLifecycle(true)
        HubIsland(
            island, rememberCover(hub, island.media), camera = camera,
            isCovered = showsAssistant && view.phase != AssistantPhase.HIDDEN
        )
    }

    /** Has to run on the main thread. */
    suspend fun run() {
        try {
            combine(hub.look, hub.showsIsland) { look, isWanted -> isWanted && look == null }
                .distinctUntilChanged().collectLatest {
                    if (it) {
                        delay(COMES_AFTER)
                        window.open()
                    } else window.close()
                }
        } finally {
            window.close()
        }
    }
}
