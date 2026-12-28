package com.example.ava.hub

import android.content.Context
import android.view.WindowManager
import androidx.core.content.ContextCompat

/**
 * Asks for as many pictures per second as the screen can show at its size. Some phones, for example those of
 * Xiaomi, keep an app that doesn't ask for it at 60.
 */
internal fun WindowManager.LayoutParams.beSmooth(context: Context) = apply {
    val display = ContextCompat.getDisplayOrDefault(context)
    val now = display.mode
    preferredDisplayModeId = display.supportedModes
        .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        .maxByOrNull { it.refreshRate }?.modeId ?: 0
}
