package com.qingyin.a306player.playback

import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.SessionCommand

@UnstableApi
internal object LocalPlayNext {
    val command = SessionCommand("musik.library.PLAY_NEXT", Bundle.EMPTY)
    private class Ticket(var pending: Boolean = true)

    private const val ITEMS = "musik.library.albumItems"
    fun arguments(items:List<MediaItem>):Bundle {
        require(items.isNotEmpty())
        if(items.size==1) return items.first().toBundleIncludeLocalConfiguration()
        return Bundle().apply {putBinder(ITEMS,androidx.media3.common.BundleListRetriever(items.map {it.toBundleIncludeLocalConfiguration()}))}
    }
    fun decode(args:Bundle):List<MediaItem> = args.getBinder(ITEMS)?.let {binder ->
        androidx.media3.common.BundleListRetriever.getList(binder).map(MediaItem::fromBundle)
    } ?: listOf(MediaItem.fromBundle(args))
    fun enqueue(player:ExoPlayer,item:MediaItem) = enqueue(player,listOf(item))
    fun enqueue(player: ExoPlayer, items: List<MediaItem>) {
        val current = player.currentMediaItemIndex
        val shuffled = mutableListOf<Int>()
        if (player.shuffleModeEnabled) {
            val timeline = player.currentTimeline
            var i = timeline.getFirstWindowIndex(true)
            while (i != C.INDEX_UNSET) {
                shuffled.add(i)
                i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
            }
        }
        val batch=items.distinctBy {it.mediaId}
        if(batch.isEmpty()) return
        val pending=batch.mapTo(hashSetOf()) {it.mediaId}
        val remaining=(0 until player.mediaItemCount).filter { it==current || !pending.remove(player.getMediaItemAt(it).mediaId) }
        val positions=remaining.withIndex().associate {it.value to it.index}
        val startNow=player.mediaItemCount==0 || player.playbackState==Player.STATE_ENDED
        for(index in player.mediaItemCount-1 downTo 0) if(index !in positions) player.removeMediaItem(index)
        val insertion=if(player.mediaItemCount==0) 0 else player.currentMediaItemIndex+1
        player.addMediaItems(insertion,batch.map {it.buildUpon().setTag(Ticket()).build()})
        if(shuffled.isNotEmpty()) {
            val kept=shuffled.filter {it in positions}
            val order=kept.map {
                val index=positions.getValue(it)
                if(index>=insertion) index+batch.size else index
            }.toMutableList()
            order.addAll(kept.indexOf(current)+1,batch.indices.map {insertion+it})
            player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order.toIntArray(),System.nanoTime()))
        }
        if (startNow) {
            player.seekToDefaultPosition(insertion)
            player.prepare()
            player.play()
        }
    }

    fun onTransition(player: ExoPlayer, item: MediaItem?, reason: Int) {
        (item?.localConfiguration?.tag as? Ticket)?.pending = false
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && player.repeatMode == Player.REPEAT_MODE_ONE) {
            val next = player.nextMediaItemIndex
            if (next != C.INDEX_UNSET && (player.getMediaItemAt(next).localConfiguration?.tag as? Ticket)?.pending == true) {
                player.seekToNextMediaItem()
            }
        }
    }
}
