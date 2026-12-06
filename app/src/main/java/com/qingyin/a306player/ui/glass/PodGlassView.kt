package com.qingyin.a306player.ui.glass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.ImageButton
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils

/**
 * Static glass for existing View pages. It is deliberately a drawable, not a
 * per-row blur: one fill + one hairline, so long library lists stay cheap.
 */
object PodGlassView {
    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun panel(
        context: Context,
        selected: Boolean = false,
        pressed: Boolean = false,
    ): GradientDrawable {
        val palette = GlassTokens.palette(context)
        GlassOpacity.initialize(context)
        val tint = GlassOpacity.tint(palette.glassTint.copy(alpha = .24f)).toArgb()
        val accent = palette.accent.toArgb()
        val base = when {
            selected -> ColorUtils.blendARGB(tint, accent, .14f)
            pressed -> ColorUtils.blendARGB(tint, accent, .08f)
            else -> tint
        }
        val top = ColorUtils.blendARGB(
            base,
            Color.WHITE,
            if (palette.dark) .08f else .24f,
        )
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, base),
        ).apply {
            cornerRadius = 16f * context.resources.displayMetrics.density
        }
    }

    fun panelStates(context: Context): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), panel(context, selected = true))
        addState(intArrayOf(android.R.attr.state_pressed), panel(context, pressed = true))
        addState(intArrayOf(), panel(context))
    }

    private fun circle(context: Context, pressed: Boolean): GradientDrawable {
        val palette = GlassTokens.palette(context)
        val tint = ColorUtils.blendARGB(
            GlassOpacity.tint(palette.glassTint).toArgb(),
            palette.accent.toArgb(),
            if (pressed) .12f else 0f,
        )
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(tint)
            setStroke(dp(context, 1f), palette.glassBorder.toArgb())
        }
    }

    fun iconButtonStates(context: Context): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), circle(context, true))
        addState(intArrayOf(), circle(context, false))
    }

    fun accentButtonStates(context: Context): StateListDrawable {
        val palette = GlassTokens.palette(context)
        fun fill(pressed: Boolean) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                if (pressed) ColorUtils.blendARGB(palette.accent.toArgb(), Color.BLACK, .12f)
                else palette.accent.toArgb()
            )
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), fill(true))
            addState(intArrayOf(), fill(false))
        }
    }

    fun styleHeaderButton(button: TextView, iconRes: Int, description: String) {
        button.setTag(com.qingyin.a306player.R.id.liquid_control, true)
        val palette = GlassTokens.palette(button.context)
        button.text = ""
        button.background = iconButtonStates(button.context)
        val glyph = contextDrawable(button, iconRes)
        button.setCompoundDrawables(glyph, null, null, null)
        button.compoundDrawableTintList = ColorStateList.valueOf(palette.text.toArgb())
        button.gravity = Gravity.CENTER
        button.setPadding(dp(button.context, 12f), 0, dp(button.context, 12f), 0)
        button.minWidth = dp(button.context, 48f)
        button.minHeight = dp(button.context, 48f)
        button.isAllCaps = false
        button.contentDescription = description
    }

    private fun contextDrawable(button: TextView, iconRes: Int) =
        requireNotNull(button.context.getDrawable(iconRes)).mutate().apply {
            val size = dp(button.context, 24f)
            setBounds(0, 0, size, size)
        }

    fun styleIconButton(button: ImageButton, iconRes: Int, description: String) {
        val palette = GlassTokens.palette(button.context)
        button.setImageResource(iconRes)
        button.imageTintList = ColorStateList.valueOf(palette.text.toArgb())
        button.background = iconButtonStates(button.context)
        button.scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        button.setPadding(dp(button.context, 10f), dp(button.context, 10f),
            dp(button.context, 10f), dp(button.context, 10f))
        button.contentDescription = description
        button.minimumWidth = dp(button.context, 48f)
        button.minimumHeight = dp(button.context, 48f)
    }
}
