package com.qingyin.a306player.ui

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View

/** One real Gaussian surface for Compose settings dialogs. */
object GlassDialogBlur {
    private var target: View? = null

    fun apply(view: View?) {
        if (Build.VERSION.SDK_INT < 31 || view == null) return
        target = view
        val density = view.resources.displayMetrics.density
        val radius = 5f * density
        view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
    }

    fun clear() {
        if (Build.VERSION.SDK_INT >= 31) target?.setRenderEffect(null)
        target = null
    }
}
