package com.qingyin.a306player.ui.glass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.qingyin.a306player.R
import com.qingyin.a306player.playback.PlaybackMode

/** One simple frosted list, no per-row Compose/shader or re-created row children. */
class PlayerQueuePanel(
    context: Context,
    private val onPick: (Int) -> Unit,
    private val onMore: (Int) -> Unit,
    onMode: () -> Unit,
    onClear: () -> Unit,
) : LinearLayout(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private val summary = label(14, R.color.text_secondary)
    private val mode = Button(context).apply {
        textSize = 14f; minWidth = 0; minimumWidth = 0
        setPadding(0,0,0,0); isAllCaps = false
        setTextColor(context.getColor(R.color.text_primary))
        contentDescription = "切换队列播放模式"
        setOnClickListener { onMode() }
    }
    private val empty = label(16, R.color.text_secondary).apply {
        text = "队列还没有歌曲\n从音乐库选择一首音乐"
        gravity = Gravity.CENTER; setLineSpacing(dp(6).toFloat(), 1f)
    }
    private val rows = QueueRows()
    val list = RecyclerView(context).apply {
        id = R.id.playerQueueList
        layoutManager = LinearLayoutManager(context)
        adapter = rows; itemAnimator = null
        clipToPadding = false
        setPadding(dp(6),dp(6),dp(6),dp(6))
        background = null
        isVerticalFadingEdgeEnabled=true
        setFadingEdgeLength(dp(32))
    }
    private val clear = Button(context).apply {
        text = "清空队列"; textSize = 14f; isAllCaps = false
        setTextColor(context.getColor(R.color.text_secondary))
        setOnClickListener { onClear() }
    }
    init {
        orientation = VERTICAL
        for(button in listOf(mode,clear)) {
            button.backgroundTintList=null
            button.background=PodGlassView.panelStates(context)
            button.stateListAnimator=null
            button.textSize=15f
            button.minimumHeight=dp(48)
        }
        setPadding(dp(4), 0, dp(4), 0)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(summary, LayoutParams(0, dp(56), 1f))
            addView(mode, LayoutParams(dp(80), dp(48)))
        }, LayoutParams(-1,dp(56)))
        addView(FrameLayout(context).apply {
            addView(list, FrameLayout.LayoutParams(-1,-1))
            addView(empty, FrameLayout.LayoutParams(-1,-1))
        }, LayoutParams(-1,0,1f))
        addView(clear, LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
    }
    private var boundTimeline: androidx.media3.common.Timeline? = null

    fun bind(player: Player) {
        val timeline = player.currentTimeline
        var changed = false
        if (boundTimeline !== timeline) {
            val items = (0 until player.mediaItemCount).map(player::getMediaItemAt)
            changed = rows.items != items
            if (changed) rows.items = items
            boundTimeline = timeline
        }
        val next = rows.items
        val old = rows.current
        val oldPlaying = rows.playing
        rows.current = player.currentMediaItemIndex
        rows.playing = player.isPlaying
        if (changed) rows.notifyDataSetChanged()
        else if (old != rows.current || oldPlaying != rows.playing) {
            if (old in next.indices) rows.notifyItemChanged(old)
            if (rows.current in next.indices && old != rows.current) rows.notifyItemChanged(rows.current)
        }
        summary.text = if(next.isEmpty()) "尚未添加歌曲" else "${next.size} 首 · 当前 ${rows.current + 1}"
        mode.text = when(PlaybackMode.from(player)) {
            PlaybackMode.ORDER -> "顺序"; PlaybackMode.SHUFFLE -> "随机"; PlaybackMode.REPEAT_ONE -> "单曲"
        }
        mode.contentDescription = "播放模式：${mode.text}，点击切换"
        empty.visibility = if(next.isEmpty()) VISIBLE else GONE
        clear.isEnabled = next.isNotEmpty(); clear.alpha = if(clear.isEnabled) 1f else .4f
    }
    fun scrollToCurrent() {
        if(rows.current in rows.items.indices) (list.layoutManager as LinearLayoutManager)
            .scrollToPositionWithOffset(rows.current, dp(6))
    }
    private fun label(size: Int, color: Int) = TextView(context).apply {
        textSize = size.toFloat(); setTextColor(context.getColor(color)); gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
    }
    private inner class QueueRows : RecyclerView.Adapter<QueueRows.Holder>() {
        var items = emptyList<MediaItem>()
        var current = -1
        var playing = false
        inner class Holder(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
            val number = label(13, R.color.text_secondary).apply { gravity = Gravity.CENTER }
            val title = label(16,R.color.text_primary).apply {
                maxLines=2; ellipsize=TextUtils.TruncateAt.END
            }
            val artist = label(14,R.color.text_secondary).apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END }
            val more = ImageButton(context).apply {
                setImageResource(R.drawable.ic_glass_more)
                imageTintList = ColorStateList.valueOf(context.getColor(R.color.text_secondary))
                background = null; setPadding(dp(12),dp(12),dp(12),dp(12))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            init {
                row.addView(number,LayoutParams(dp(28),dp(48)))
                row.addView(LinearLayout(context).apply {
                    orientation = VERTICAL
                    addView(title,LayoutParams(-1,-2))
                    addView(artist,LayoutParams(-1,-2).apply { topMargin = dp(4) })
                },LayoutParams(0,-2,1f))
                row.addView(more,LayoutParams(dp(48),dp(48)))
                row.setOnClickListener { bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let(onPick) }
                more.setOnClickListener { bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let(onMore) }
            }
        }
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(76)
            setPadding(dp(2), dp(10), 0, dp(10))
            layoutParams = RecyclerView.LayoutParams(-1,-2).apply { bottomMargin = dp(4) }
        })
        override fun onBindViewHolder(h: Holder, position: Int) {
            val item = items[position]
            val active = position == current
            h.row.background = null
            h.row.isSelected = active
            h.number.text = if(active) (if(playing) "▶" else "Ⅱ") else (position + 1).toString()
            h.number.setTextColor(if(active) GlassTokens.accentArgb(context) else context.getColor(R.color.text_secondary))
            h.title.text = item.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "未命名"
            h.title.setTextColor(if(active) GlassTokens.accentArgb(context) else context.getColor(R.color.text_primary))
            h.title.setTypeface(null, if(active) Typeface.BOLD else Typeface.NORMAL)
            h.artist.text = item.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "未知艺术家"
            h.more.contentDescription = "曲目操作：${h.title.text}"
            h.row.contentDescription = "${if(active) "当前曲目，" else ""}${h.title.text}，${h.artist.text}"
        }
    }
}
