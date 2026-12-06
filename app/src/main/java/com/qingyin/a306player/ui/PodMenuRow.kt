package com.qingyin.a306player.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.glass.GlassTokens
import com.qingyin.a306player.ui.glass.PodGlassView

/** Shared touch row for local menus, online lists and choice pages. */
class PodMenuRow(context: Context) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val titleView = TextView(context)
    val detailView = TextView(context)
    private val leading = TextView(context)
    private val trailing = TextView(context)
    init {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        isClickable = true; isFocusable = true
        background = background(context)
        fun style(text: TextView, size: Float, secondary: Boolean = false) {
            text.textSize = size; text.isDuplicateParentStateEnabled = true
            text.setTextColor(colors(context, secondary))
            text.maxLines = 1; text.ellipsize = TextUtils.TruncateAt.END
        }
        style(leading, 18f, true); leading.gravity = Gravity.CENTER
        addView(leading, LayoutParams(dp(30), -1))
        val labels = LinearLayout(context).apply { orientation = VERTICAL; isDuplicateParentStateEnabled = true }
        style(titleView, GlassTokens.row14.value); style(detailView, GlassTokens.auxiliary12.value, true)
        detailView.setPadding(0, dp(3), 0, 0)
        labels.addView(titleView); labels.addView(detailView)
        addView(labels, LayoutParams(0, -2, 1f))
        style(trailing, 20f, true); trailing.gravity = Gravity.CENTER
        addView(trailing, LayoutParams(dp(26), -1))
        // One focusable row read once; otherwise TalkBack duplicates title/detail/arrow.
        for (child in listOf(leading, titleView, detailView, trailing)) {
            child.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            child.isFocusable = false
        }
    }
    fun bind(
        title: String,
        detail: String = "",
        icon: String = "",
        accessory: String = "›",
        iconRes: Int = 0,
    ) {
        titleView.text = title; detailView.text = detail
        detailView.visibility = if (detail.isEmpty()) GONE else VISIBLE
        if (iconRes != 0) {
            leading.text = ""
            leading.setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, 0, 0)
            leading.compoundDrawableTintList = ColorStateList.valueOf(
                GlassTokens.accentArgb(context)
            )
            leading.visibility = VISIBLE
        } else {
            leading.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0)
            leading.text = icon
            leading.visibility = if (icon.isEmpty()) GONE else VISIBLE
        }
        trailing.text = accessory; trailing.visibility = if (accessory.isEmpty()) GONE else VISIBLE
        contentDescription = listOf(title, detail).filter { it.isNotEmpty() }.joinToString("，")
    }
    companion object {
        fun colors(context: Context, secondary: Boolean = false) = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(context.getColor(R.color.text_primary), context.getColor(if (secondary) R.color.text_secondary else R.color.text_primary)))
        fun background(context: Context): StateListDrawable = PodGlassView.panelStates(context)
    }
}
