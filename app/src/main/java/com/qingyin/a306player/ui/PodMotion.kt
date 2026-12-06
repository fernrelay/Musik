package com.qingyin.a306player.ui

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator

/** A single motion scale for the display, menus and artwork. No layout animation. */
object PodMotion {
    const val PAGE_MS = 190L
    const val FOCUS_MS = 130L
    const val FADE_MS = 140L
    val easing = PathInterpolator(.2f, 0f, .2f, 1f)

    // Transitions are a fixed part of the Musik shell. The old settings toggle
    // is intentionally gone; only the system animator-duration accessibility
    // setting can suppress motion.
    fun enabled(@Suppress("UNUSED_PARAMETER") view: View) = ValueAnimator.areAnimatorsEnabled()

    fun reset(view: View) {
        view.animate().withEndAction(null).withStartAction(null).setListener(null).cancel()
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotationY = 0f
        view.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    fun enter(view: View, direction: Int = 1) {
        val interruptedX = view.translationX
        reset(view)
        if (!enabled(view)) return
        view.translationX = if (interruptedX != 0f) interruptedX else direction * 10f * view.resources.displayMetrics.density
        // Keep the destination legible from its first frame, including on a slow device.
        view.animate().translationX(0f).setDuration(PAGE_MS).setInterpolator(easing).start()
    }

    fun fade(view: View) {
        reset(view)
        if (!enabled(view)) return
        view.alpha = .75f
        view.animate().alpha(1f).setDuration(FADE_MS).setInterpolator(easing).start()
    }
}
