package com.example.ava.hub

import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import com.example.ava.hub.ui.LightProgram
import timber.log.Timber
import android.graphics.RenderEffect as AndroidRenderEffect

/** Runs on the graphics chip, Android has had that since version 13. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidLight(source: String) : LightProgram {
    private val shader = RuntimeShader(source)

    override fun set(name: String, vararg values: Float) = shader.setFloatUniform(name, values)

    override fun brush(): Brush = ShaderBrush(shader)

    override fun effect(blur: Float): RenderEffect {
        val program = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
        if (blur <= 0) return program.asComposeRenderEffect()
        val soft = AndroidRenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP)
        return AndroidRenderEffect.createChainEffect(program, soft).asComposeRenderEffect()
    }
}

internal val androidLight: (String) -> LightProgram? = { source ->
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) null
    else runCatching { AndroidLight(source) }
        .onFailure { Timber.e(it, "The graphics chip doesn't understand the program") }.getOrNull()
}
