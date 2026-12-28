package com.example.ava.hub.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toIntSize

/** What is behind the glass that moves. It is only kept while there is such glass. */
@Stable
internal class Backdrop(val layer: GraphicsLayer) {
    var users by mutableIntStateOf(0)
}

internal val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Keeps the drawing for the glass above it. The graphics chip has it anyway, so this costs nothing. */
internal fun Modifier.asBackdrop(behind: Backdrop) = drawWithContent {
    if (behind.users == 0) return@drawWithContent drawContent()
    behind.layer.record { this@drawWithContent.drawContent() }
    drawLayer(behind.layer)
}

/** What is behind this glass, null if the device can't bend it. */
@Composable
private fun useBackdrop(): GraphicsLayer? {
    val behind = LocalBackdrop.current
    val maker = LocalLightMaker.current
    val isAble = remember(maker) { maker(LIQUID_GLASS) != null }
    if (behind == null || !isAble) return null
    DisposableEffect(behind) {
        behind.users++
        onDispose { behind.users-- }
    }
    return behind.layer
}

/**
 * Liquid glass that really bends what is behind it, whatever that is. The widgets don't need that:
 * they stand still, so theirs is made once (see [makeGlass]). This one is worked out by the graphics
 * chip, only for the size of the glass and only when something changes. A finger lights it up unless it
 * isn't [isTouchable].
 */
@Composable
internal fun LiquidGlass(
    corner: Dp, modifier: Modifier = Modifier, isTouchable: Boolean = true, content: @Composable BoxScope.() -> Unit
) {
    val behind = useBackdrop()
    val maker = LocalLightMaker.current
    val program = remember(maker) { maker(LIQUID_GLASS) }
    if (behind == null || program == null) {
        Box(modifier.background(Color(0xF21C1C1E), SmoothShape(110f)), content = content)
        return
    }
    val glass = rememberGraphicsLayer()
    var place by remember { mutableStateOf(Offset.Zero) }
    // a finger lights the glass up from inside
    var finger by remember { mutableStateOf(Offset.Zero) }
    var isTouched by remember { mutableStateOf(false) }
    val touch by animateFloatAsState(if (isTouched) 1f else 0f, spring(1f, if (isTouched) 900f else 160f))
    Box(
        modifier
            .onGloballyPositioned { place = it.positionInRoot() }
            .then(if (!isTouchable) Modifier else Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                        isTouched = change.pressed
                        if (change.pressed) finger = change.position
                    }
                }
            })
            .drawBehind {
                program.apply {
                    set("size", size.width, size.height)
                    set("dp", density)
                    set("corner", corner.value)
                    set("finger", finger.x, finger.y)
                    set("touch", touch)
                }
                glass.renderEffect = program.effect(9.dp.toPx())
                glass.record(size.toIntSize()) { translate(-place.x, -place.y) { drawLayer(behind) } }
                drawLayer(glass)
            },
        content = content
    )
}

/** A whole screen of frosted glass in this colour, or only [plain] if the device can't do that. It comes with [strength]. */
@Composable
internal fun Modifier.softBackdrop(color: Color, plain: Color, strength: () -> Float): Modifier {
    val behind = useBackdrop() ?: return drawBehind { drawRect(plain, alpha = strength()) }
    val glass = rememberGraphicsLayer()
    return drawBehind {
        val radius = 26.dp.toPx()
        glass.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
        glass.alpha = strength()
        glass.record(size.toIntSize()) { drawLayer(behind) }
        drawLayer(glass)
        drawRect(color, alpha = strength())
    }
}

// Lengths are in dp, except size and finger in pixels. The content is already soft.
private const val LIQUID_GLASS = """
uniform shader content;
uniform float2 size;
uniform float dp;
uniform float corner;
uniform float2 finger;
uniform float touch;

float shape(float2 q, float2 reach) {
    float2 a = abs(q) - reach + corner * 1.18;
    float2 m = max(a, 0.0);
    // a little squarer than a circle, so that the corner starts softly
    float far = pow(pow(m.x, 2.5) + pow(m.y, 2.5), 0.4);
    return min(max(a.x, a.y), 0.0) + far - corner * 1.18;
}

half4 main(float2 at) {
    float2 reach = size / (2.0 * dp);
    float2 q = at / dp - reach;
    float d = shape(q, reach);
    float inside = clamp(0.5 - d * dp, 0.0, 1.0);
    if (inside <= 0.0) return half4(0);
    float depth = max(-d, 0.0);
    float3 color;
    float3 light = float3(0);
    if (depth < 24.0) {
        float2 n = float2(shape(q + float2(0.5, 0), reach) - shape(q - float2(0.5, 0), reach),
            shape(q + float2(0, 0.5), reach) - shape(q - float2(0, 0.5), reach));
        n /= max(length(n), 0.001);
        // a round edge: the further out, the more it squeezes together what is behind
        float steep = 1.0 - depth / 24.0;
        float2 bend = -n * (1.0 - sqrt(max(1.0 - steep * steep, 0.0))) * 58.0 * dp;
        color = float3(content.eval(at + bend * 0.90).r, content.eval(at + bend).g, content.eval(at + bend * 1.10).b);
        // light from the top left, and what leaves the glass on the other side
        float side = dot(n, float2(-0.45, -0.89));
        float line = (depth - 0.7) / 0.7; // pow() can't take what is below zero on every chip
        float edge = exp(-line * line);
        light = float3(0.96, 0.98, 1.0) * edge * (0.10 + 0.62 * pow(max(side, 0.0), 1.6) + 0.42 * pow(max(-side, 0.0), 2.0));
        light += float3(0.8, 0.88, 1.0) * exp(-depth / 5.0) * (0.05 + 0.09 * abs(side));
    } else color = content.eval(at).rgb;
    // stronger colours, then dark enough for white letters whatever is behind
    float grey = dot(color, float3(0.299, 0.587, 0.114));
    color = clamp(mix(float3(grey), color, 1.55), 0.0, 1.0);
    color = mix(color, float3(0.075, 0.085, 0.115), 0.50 + 0.26 * grey);
    color += light;
    float2 f = (at - finger) / dp;
    color += float3(0.9, 0.94, 1.0) * touch * (0.13 * exp(-dot(f, f) / 5200.0) + 0.05);
    return half4(half3(min(color, float3(1)) * inside), inside);
}
"""
