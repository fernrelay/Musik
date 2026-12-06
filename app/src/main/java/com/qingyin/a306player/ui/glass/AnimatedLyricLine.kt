package com.qingyin.a306player.ui.glass

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.view.animation.DecelerateInterpolator
import com.qingyin.a306player.ui.PodMotion
import kotlin.math.roundToInt

class AnimatedLyricLine(context: Context) : android.widget.TextView(context) {
    private var animator: ValueAnimator? = null
    private var emphasis = 0f
    private var active = false
    private var sung = 0f
    private val softness = Array<RenderEffect?>(5) { step ->
        if (step == 0) null else (step * .47f * resources.displayMetrics.density).let {
            RenderEffect.createBlurEffect(it, it, Shader.TileMode.CLAMP)
        }
    }
    private var lastBlur = -1
    private val sungRegion = Path()

    init { setTextColor(0x9cffffff.toInt()) }

    fun setActive(value: Boolean, animated: Boolean) {
        animator?.cancel()
        active = value
        sung = 0f
        val target = if (value) 1f else 0f
        if (!animated || !PodMotion.enabled(this) || !isShown) { drawEmphasis(target); return }
        animator = ValueAnimator.ofFloat(emphasis, target).apply {
            duration = 330
            interpolator = DecelerateInterpolator()
            addUpdateListener { drawEmphasis(it.animatedValue as Float) }
            start()
        }
    }

    fun setSungFraction(value: Float) {
        if (sung != value) { sung = value; invalidate() }
    }

    private fun drawEmphasis(value: Float) {
        emphasis = value
        pivotX = paddingLeft.toFloat(); pivotY = height * .5f
        scaleX = .975f + .025f * value; scaleY = scaleX
        alpha = .36f + .64f * value
        val step = ((1f - value) * softness.lastIndex).roundToInt()
        if (lastBlur != step) { setRenderEffect(softness[step]); lastBlur = step }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lines = layout ?: return
        if (!active || sung <= 0f || text.isEmpty()) return
        val offset = sung * text.length
        val oldColor = paint.color
        val save = canvas.save()
        canvas.translate(compoundPaddingLeft.toFloat(), totalPaddingTop.toFloat())
        paint.color = Color.WHITE
        sungRegion.rewind()
        for (i in 0 until lines.lineCount) {
            val start = lines.getLineStart(i)
            val end = lines.getLineVisibleEnd(i)
            if (offset <= start) break
            if (end <= start) continue
            var left = lines.getLineLeft(i)
            var right = lines.getLineRight(i)
            if (offset < end) {
                val rtl = lines.getParagraphDirection(i) < 0
                val before = offset.toInt()
                val x0 = lines.getPrimaryHorizontal(before)
                val x1 = if (before + 1 == end) {
                    if (rtl) left else right
                } else lines.getPrimaryHorizontal(before + 1)
                val edge = x0 + (x1 - x0) * (offset - before)
                if (rtl) left = edge else right = edge
            }
            sungRegion.addRect(left, lines.getLineTop(i).toFloat(), right,
                lines.getLineBottom(i).toFloat(), Path.Direction.CW)
        }
        canvas.clipPath(sungRegion)
        lines.draw(canvas)
        paint.color = oldColor
        canvas.restoreToCount(save)
    }

    fun reveal(order: Int) {
        if (!PodMotion.enabled(this) || !isShown) return
        animate().cancel()
        translationY = 7f * resources.displayMetrics.density
        animate().translationY(0f).setStartDelay((order % 4) * 16L)
            .setDuration(260).setInterpolator(DecelerateInterpolator()).start()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel(); animate().cancel()
        translationY = 0f
        super.onDetachedFromWindow()
    }
}
