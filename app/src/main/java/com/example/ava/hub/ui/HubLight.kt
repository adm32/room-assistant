package com.example.ava.hub.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RenderEffect

/** A small program for the graphics chip that decides the colour of every pixel. */
interface LightProgram {
    fun set(name: String, vararg values: Float)

    /** Draws on top of what is there. */
    fun brush(): Brush

    /** Changes what a layer shows, which the program knows as "content" and gets softer by [blur] pixels. */
    fun effect(blur: Float = 0f): RenderEffect
}

/** Makes a [LightProgram], or null if the device is too old for it (below Android 13). */
val LocalLightMaker = staticCompositionLocalOf<(String) -> LightProgram?> { { null } }

/** The drop on top of a screen it can see, so the glass bends what is behind it. */
internal val DROP_OVER_CONTENT = """
uniform shader content;
float4 under(float2 p) { return float4(content.eval(clamp(p, float2(0.5), size - 0.5))); }
""".let { DROP_VALUES + it + DROP_OF_GLASS }

/** The drop on top of another app, whose pixels Android doesn't tell. */
internal val DROP_ALONE = DROP_VALUES + "float4 under(float2 p) { return float4(0); }\n" + DROP_OF_GLASS

// Lengths are in dp and count from the middle of the drop, except size and middle in pixels
private const val DROP_VALUES = """
uniform float2 size;
uniform float2 middle;
uniform float dp;
uniform float time;
uniform float shown;
uniform float2 reach;   // half the width and height
uniform float corner;
uniform float oval;     // 1 is a drop, 0 a plate with round corners
uniform float black;    // how far it is black from the top
uniform float clear;    // and how long it takes to become clear glass
uniform float wave;     // the light of the voice, and how loud it is
uniform float loud;
uniform float waveAt;
uniform float dots;     // the circling dots of thinking, where they are and how far apart
uniform float2 dotsAt;
uniform float spread;
uniform float problem;
uniform float3 left;     // the colours of the light on both sides
uniform float3 right;
"""

private const val DROP_OF_GLASS = """
float shape(float2 q) {
    float2 a = abs(q) - reach + corner;
    float plate = min(max(a.x, a.y), 0.0) + length(max(a, 0.0)) - corner;
    if (oval < 0.001) return plate;
    float2 b = abs(q) / reach;
    float k = max(pow(pow(b.x, 2.22) + pow(b.y, 2.22), 1.0 / 2.22), 0.001);
    return mix(plate, length(q) * (1.0 - 1.0 / k), oval);
}

float3 tint(float x) { return mix(left, right, smoothstep(-0.75, 0.75, x)); }

// Light between three waves, white only where it is brightest. Red, green and blue are bent a little
// differently, as in a prism, so the edges play with their neighbouring colours.
float3 voice(float2 q) {
    float x = q.x / (reach.x * 0.985);
    if (abs(x) >= 1.0) return float3(0);
    float hill = pow(1.0 - x * x, 1.45);
    float high = (3.0 + 23.0 * loud) * hill;
    float3 prism = float3(-1.0, 0.0, 1.0);
    float3 y = float3(q.y - waveAt) - prism * (0.55 + 1.5 * loud) * hill * sin(time * 0.9 + 1.2 * x + 0.8);
    float3 p = prism * (0.16 + 0.26 * loud);
    float3 a = high * (0.46 + 0.42 * sin(2.6 * x + time * 3.1 + p));
    float3 b = -high * (0.46 + 0.42 * sin(3.0 * x - time * 2.5 + 1.1 - p));
    float3 c = high * 0.80 * sin(3.6 * x + time * 4.1 + 2.6 + p * 1.5);
    float edge = 0.55 + 0.05 * reach.y * (1.0 - hill);
    float3 one = smoothstep(min(a, b) - edge, min(a, b) + edge, y) * (1.0 - smoothstep(max(a, b) - edge, max(a, b) + edge, y));
    float3 two = smoothstep(min(b, c) - edge, min(b, c) + edge, y) * (1.0 - smoothstep(max(b, c) - edge, max(b, c) + edge, y));
    float3 shine = 0.9 / (abs(y - a) + 0.9) + 0.9 / (abs(y - b) + 0.9) + 0.55 / (abs(y - c) + 0.7);
    float3 light = one * 0.58 + two * 0.50 + shine * 0.24;
    light += exp(-abs(y - (a + b) * 0.5) / (2.6 + 5.0 * loud)) * 0.30;
    light *= smoothstep(0.0, 0.42, hill) * mix(hill * hill, 0.80 + 0.20 * hill, clamp(loud * 3.0, 0.0, 1.0));
    float3 base = tint(x + 0.22 * sin(time * 0.8 + q.y * 0.05));
    float most = max(light.r, max(light.g, light.b));
    float3 own = base * mix(float3(most), light, 0.45) * 1.30;
    own += (1.0 - base) * pow(clamp(most * 0.70, 0.0, 1.0), 3.0) * 0.52;
    return mix(own, float3(light.g * 1.1, light.g * 0.28, light.g * 0.20), problem);
}

// How far away the circling dots are. Close to each other they flow together.
float circle(float2 q) {
    float2 p = q - dotsAt;
    float far = 1000.0;
    for (int i = 0; i < 7; i++) {
        float n = float(i) / 7.0;
        float angle = 6.2831853 * n + time * 0.9;
        float turn = fract(time * 0.62 - n);
        float big = turn < 0.86 ? 1.0 - turn / 0.86 : (turn - 0.86) / 0.14;
        float r = mix(5.4, 1.25 + 3.1 * big * big, spread);
        float own = length(p - 12.0 * spread * float2(cos(angle), sin(angle))) - r;
        float h = clamp(0.5 + 0.5 * (own - far) / 2.4, 0.0, 1.0);
        far = mix(own, far, h) - 2.4 * h * (1.0 - h);
    }
    return far;
}

half4 main(float2 at) {
    float2 q = (at - middle) / dp;
    float4 below = under(at);
    if (shown <= 0.0 || abs(q.x) > reach.x + 80.0 || abs(q.y) > reach.y + 80.0) return half4(below);
    float d = shape(q);
    float inside = clamp(0.5 - d * dp, 0.0, 1.0) * shown;

    // around it: a soft shadow, and below it the light that comes through the glass
    float dark = 0.34 * shown * exp(-max(d, 0.0) / 13.0);
    float4 result = float4(below.rgb * (1.0 - dark), below.a * (1.0 - dark) + dark);
    float down = clamp(q.y / reach.y, 0.0, 1.6);
    float spill = wave * (0.10 + 0.30 * loud) * down * down * exp(-max(d, 0.0) / 17.0) * exp(-q.x * q.x / (reach.x * reach.x * 0.5));
    float3 near = mix(tint(q.x / reach.x), float3(1.0, 0.28, 0.2), problem);
    result.rgb += mix(float3(0.95), near, 0.7) * spill * 0.48;
    if (inside <= 0.0) return half4(min(result, float4(1)));

    float depth = max(-d, 0.0);
    float2 n = float2(shape(q + float2(0.5, 0)) - shape(q - float2(0.5, 0)), shape(q + float2(0, 0.5)) - shape(q - float2(0, 0.5)));
    n /= max(length(n), 0.001);

    float from = q.y + reach.y - 7.0 * oval * (q.x * q.x) / (reach.x * reach.x);
    float night = 1.0 - smoothstep(black, black + clear, from);
    float3 color = float3(0);
    float cover = 1.0;
    if (night < 1.0) {
        // the glass gets steeper towards the edge and shows what lies further out, squeezed together
        float steep = clamp(1.0 - depth / (30.0 + 8.0 * oval), 0.0, 1.0);
        float2 bend = n * (steep * steep * 46.0 + pow(steep, 7.0) * 26.0) * dp;
        float4 g = under(at + bend);
        float3 seen = float3(under(at + bend * 0.93).r, g.g, under(at + bend * 1.07).b);
        cover = mix(max(g.a, 0.16), 1.0, night);
        color = seen * (0.86 - 0.16 * oval) + mix(float3(0.92), near, 0.6 * wave) * (0.035 + 0.12 * wave * (0.4 + loud) * exp(-abs(q.y - waveAt) / 24.0));
        color *= 1.0 - night;
    }
    // the edge catches light, most of all below
    float line = (depth - 0.75) / 0.75; // pow() can't take what is below zero on every chip
    float rim = exp(-line * line);
    float low = smoothstep(-0.25, 1.0, n.y);
    color += mix(float3(0.95), near, 0.45) * (rim * (0.09 + 0.74 * low) + exp(-depth / 4.5) * low * 0.16);
    color += near * rim * (1.0 - abs(n.y)) * 0.16;

    if (wave > 0.0) {
        float3 light = voice(q) * wave;
        color = color * (1.0 - clamp(light.g, 0.0, 1.0) * 0.6) + light;
    }
    if (dots > 0.0) {
        float far = circle(q);
        float3 own = tint((q.x - dotsAt.x) / 13.0);
        color += dots * (mix(own, float3(1), 0.35) * clamp(0.5 - far * dp * 0.7, 0.0, 1.0) + own * 0.34 * exp(-max(far, 0.0) / 3.0));
    }
    color = min(color, float3(1));
    cover = max(cover, max(color.r, max(color.g, color.b)) * 0.8);
    result.rgb = result.rgb * (1.0 - inside) + color * inside;
    result.a = result.a * (1.0 - inside) + cover * inside;
    return half4(min(result, float4(1)));
}
"""
