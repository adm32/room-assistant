package com.example.ava.hub.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The apps are prepared this long after the home screen, so that it is there quickly and they open at once. */
private const val PREPARES_AFTER = 900L

/**
 * All apps, with a search. The list comes up with the finger as far as [pull] says, [way] pixels are the
 * whole way, and at its top it can be pulled down again.
 */
@Composable
internal fun AllApps(
    apps: List<HubApp>, insets: PaddingValues, pull: Pull, way: Float, isOpen: Boolean, onHold: (HubApp, Rect) -> Unit,
    onClose: () -> Unit, onOpen: (HubApp, Rect) -> Unit
) {
    var isReady by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val tile = with(density) { (LocalPoint.current * 60).toPx() }.roundToInt()
    LaunchedEffect(apps, tile) {
        if (!isReady) kotlinx.coroutines.withTimeoutOrNull(PREPARES_AFTER) { snapshotFlow { pull.at }.first { it > 0 } }
        isReady = true
        withContext(Dispatchers.Default) { for (app in apps) app.makeTile(tile, density) }
    }
    if (!isReady) return

    var words by remember { mutableStateOf("") }
    val shown = remember(apps, words) { apps.matching(words) { it.label } }
    val grid = rememberLazyGridState()
    val focus = LocalFocusManager.current
    val close by rememberUpdatedState(onClose)
    val isSeen by remember { derivedStateOf { pull.at > 0f } }
    val keyboard = LocalSoftwareKeyboardController.current
    // else the keyboard is there again when somebody comes back to the home screen: Android looks for the first thing
    // that can have the focus, and that is what somebody typed into before
    var mayType by remember { mutableStateOf(true) }
    val isThere by rememberUpdatedState(isOpen)
    fun stopTyping() {
        mayType = false
        focus.clearFocus()
        keyboard?.hide()
    }
    LaunchedEffect(isOpen) { if (!isOpen) stopTyping() }
    val open = { app: HubApp, from: Rect ->
        stopTyping()
        onOpen(app, from)
    }
    // the next time it begins at the top again
    LaunchedEffect(isSeen) {
        if (isSeen) return@LaunchedEffect
        words = ""
        grid.scrollToItem(0)
    }
    LaunchedEffect(words) { grid.scrollToItem(0) }
    val followsFinger = remember(pull, way) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // while it is on its way the finger moves all of it
                if (source != NestedScrollSource.UserInput || pull.at >= 0.999f) return Offset.Zero
                pull.by(-available.y / way)
                return Offset(0f, available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                pull.by(-available.y / way)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.at >= 0.999f) {
                    pull.go(true)
                    return Velocity.Zero
                }
                if (!pull.letGo(-available.y / way)) close()
                return available
            }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            // it is composed all the time, but only there while somebody can see it
            .layout { measurable, constraints ->
                val it = measurable.measure(constraints)
                layout(it.width, it.height) { if (isSeen) it.place(0, 0) }
            }
            .graphicsLayer {
                translationY = (1 - pull.at) * way * 0.9f
                alpha = smooth(0.12f, 0.75f, pull.at)
                compositingStrategy = if (pull.at < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .nestedScroll(followsFinger)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) mayType = true
                }
            }
            .pointerInput(Unit) { detectTapGestures { close() } }
            .padding(top = insets.calculateTopPadding() + 12.dp)
            .padding(horizontal = 14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).background(Color.White.copy(alpha = 0.14f), SmoothShape(0.5f))
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Canvas(Modifier.size(20.dp)) { drawArt("search", center, size.width, secondary, line = 2f) }
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (words.isEmpty()) Words("Search", 17f, color = secondary)
                BasicTextField(
                    words, { words = it }, Modifier.fillMaxWidth().focusProperties { canFocus = mayType && isThere }.semantics { contentDescription = "Search" },
                    singleLine = true,
                    textStyle = TextStyle(Color.White, 17.sp, FontWeight.Bold, fontFamily = LocalHubFonts.current.text),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    // the first one that was found
                    keyboardActions = KeyboardActions(onGo = { if (words.isNotBlank()) shown.firstOrNull()?.let { open(it, Rect.Zero) } }),
                    cursorBrush = SolidColor(Color.White)
                )
            }
            if (words.isNotEmpty()) Box(Modifier.size(28.dp).press("Clear") { words = "" }, Alignment.Center) {
                Canvas(Modifier.size(15.dp)) { drawArt("close", center, size.width, secondary, line = 2.6f) }
            }
        }
        LazyVerticalGrid(
            GridCells.Fixed(4), Modifier.weight(1f).padding(top = 10.dp), grid,
            contentPadding = PaddingValues(top = 8.dp, bottom = insets.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            items(shown, key = { it.key }, contentType = { 0 }) {
                AppCell(it, 60f, Modifier.animateItem(), TextStyle.Default, onHold, open)
            }
        }
    }
}

/** First the ones whose name begins with it, then the ones with a word that does, and then the rest. */
internal fun <T> List<T>.matching(words: String, label: (T) -> String): List<T> {
    val looked = words.trim()
    if (looked.isEmpty()) return this
    return filter { label(it).contains(looked, ignoreCase = true) }.sortedBy {
        if (label(it).startsWith(looked, ignoreCase = true)) 0 else if (" ${label(it)}".contains(" $looked", ignoreCase = true)) 1 else 2
    }
}
