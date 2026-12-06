package com.qingyin.a306player.ui

import android.content.Context
import android.util.AttributeSet
import androidx.recyclerview.widget.RecyclerView

/** Scroll padding positions the current lyric. Edge fades belong at the visible viewport boundaries. */
class LyricListView(context: Context, attrs: AttributeSet?) : RecyclerView(context, attrs) {
    var visibleBottom: Int = Int.MAX_VALUE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    override fun isPaddingOffsetRequired() = true
    override fun getTopPaddingOffset() = -paddingTop
    override fun getBottomPaddingOffset() = paddingBottom - (height - visibleBottom.coerceIn(0, height))
}
