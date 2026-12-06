package com.qingyin.a306player.ui

import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.animation.PathInterpolator
import androidx.core.view.children
import com.qingyin.a306player.databinding.ActivityNowPlayingBinding
import kotlin.math.abs
import kotlin.math.roundToInt

/** Keeps the measured cover, caption and transport in place while the lyric mode changes. */
internal class LyricPresentation(private val b: ActivityNowPlayingBinding) {
    private val stack = requireNotNull(b.transportStack)
    private val lyrics = b.lyricsStage
    private val labels = (b.captionLabels as ViewGroup).getChildAt(0)
    private val transport = stack.children.dropWhile { it !== b.playingSource }.drop(1).toList()
    private val density = stack.resources.displayMetrics.density
    private val easing = PathInterpolator(.22f, .68f, .16f, 1f)
    private var morph: ValueAnimator? = null
    private var controls: ValueAnimator? = null
    private var fraction = 0f
    private var hidden = 0f
    private var visible = false
    private var running = false
    private var allowIdle = false
    private val hide = Runnable {
        val accessibility = stack.context.getSystemService(AccessibilityManager::class.java)
        if (visible && running && allowIdle && !accessibility.isTouchExplorationEnabled &&
            !stack.isPressed) moveControls(1f)
    }

    init {
        b.playerBody?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (visible || fraction > 0f) stack.post { if (visible || fraction > 0f) draw() }
        }
    }

    fun show(value: Boolean, animate: Boolean, finished: (() -> Unit)? = null) {
        if (visible == value && finished == null) return
        visible = value
        morph?.removeAllListeners()
        morph?.cancel()
        val end = if (value) 1f else 0f
        if (value) lyrics.visibility = View.VISIBLE
        wake()
        if (!animate || !PodMotion.enabled(stack) || stack.width == 0 || fraction == end) {
            fraction = end
            draw()
            if (!value) lyrics.visibility = View.INVISIBLE
            finished?.invoke()
            return
        }
        morph = ValueAnimator.ofFloat(fraction, end).apply {
            duration = (390 * abs(end - fraction)).toLong().coerceAtLeast(1)
            interpolator = easing
            addUpdateListener { fraction = it.animatedValue as Float; draw() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!visible) lyrics.visibility = View.INVISIBLE
                    finished?.invoke()
                }
            })
            start()
        }
    }

    fun playback(isRunning: Boolean, hasLyrics: Boolean) {
        if (running == isRunning && allowIdle == hasLyrics) return
        running = isRunning
        allowIdle = hasLyrics
        wake()
    }

    fun wake() {
        stack.removeCallbacks(hide)
        if (hidden > 0f || controls?.isRunning == true) moveControls(0f)
        if (visible && running && allowIdle) stack.postDelayed(hide, 5000)
    }

    private fun moveControls(target: Float) {
        controls?.cancel()
        controls = ValueAnimator.ofFloat(hidden, target).apply {
            duration = if (PodMotion.enabled(stack)) 280 else 0
            interpolator = easing
            addUpdateListener { hidden = it.animatedValue as Float; draw() }
            start()
        }
    }

    private fun draw() {
        val art = b.albumArt
        if (art.width == 0) return
        val edge = minOf(68f * density, art.width * .26f)
        val f = fraction
        art.pivotX = 0f; art.pivotY = 0f
        art.scaleX = 1f + (edge / art.width - 1f) * f
        art.scaleY = art.scaleX
        art.translationX = -art.left * f
        art.translationY = (2f * density - art.top) * f
        val caption = b.captionLabels
        caption.translationY = ((edge - caption.height) * .5f + 2f * density - caption.top) * f
        val inset = (edge + 12f * density) * f
        labels.pivotX = 0f; labels.pivotY = labels.height * .5f
        labels.scaleX = 1f - .15f * f; labels.scaleY = labels.scaleX
        labels.translationX = inset
        labels.clipBounds = if (f == 0f) null else Rect(0, 0,
            ((labels.width - inset) / labels.scaleX).roundToInt().coerceAtLeast(0), labels.height)
        lyrics.alpha = ((f - .18f) / .82f).coerceIn(0f, 1f)
        lyrics.translationY = (1f-f) * 22f * density
        val first = transport.first()
        val h = hidden * f
        val bottom = first.top + (stack.height - first.top) * h
        val visibleHeight = (bottom - lyrics.top).roundToInt().coerceIn(0, lyrics.height)
        lyrics.clipBounds = Rect(0, 0, lyrics.width, visibleHeight)
        val list = b.lyricList
        list.visibleBottom = visibleHeight - (list.parent as View).top - list.top
        transport.forEach { row ->
            row.visibility = if (h >= .995f) View.INVISIBLE else View.VISIBLE
            row.alpha = 1f - h
            row.translationY = 18f * density * h
        }
    }

    fun dispose() {
        visible = false
        stack.removeCallbacks(hide)
        morph?.removeAllListeners(); morph?.cancel(); controls?.cancel()
    }
}
