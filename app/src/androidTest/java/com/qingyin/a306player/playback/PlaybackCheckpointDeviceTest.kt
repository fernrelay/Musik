package com.qingyin.a306player.playback

import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.diagnostics.PlaybackExtras
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PlaybackCheckpointDeviceTest {
    @Test fun steadyQueueSkipsItemReadsAndMixedQueueKeepsLocalCheckpoint() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val prefix = UUID.randomUUID().toString()
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                context.getSharedPreferences(prefix + name, mode)
        }
        try {
            instrument.runOnMainSync {
                val exo = ExoPlayer.Builder(context).build()
                try {
                    val store = PlaybackStateStore(isolated)
                    var reads = 0
                    val counted = object : ForwardingPlayer(exo) {
                        override fun getMediaItemAt(index: Int): MediaItem {
                            reads++
                            return super.getMediaItemAt(index)
                        }
                    }
                    val local = (0..2).map { MediaItem.fromUri("file:///fixture-$it.mp3") }
                    exo.setMediaItems(local, 1, 1200)
                    store.save(counted)
                    assertTrue(reads > 0)
                    reads = 0
                    exo.seekTo(2, 4500)
                    store.save(counted)
                    assertEquals(0, reads)
                    val remote = MediaItem.Builder().setUri("qingyin-qq://fixture")
                        .setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().apply {
                            putBoolean(PlaybackExtras.IS_QQ_ONLINE, true)
                        }).build()).build()
                    exo.addMediaItem(remote)
                    exo.seekTo(3, 75)
                    store.save(counted)
                    reads = 0
                    store.save(counted)
                    assertEquals(0, reads)
                    store.restore(exo)
                    assertEquals(3, exo.mediaItemCount)
                    assertEquals(2, exo.currentMediaItemIndex)
                    assertEquals(4500L, exo.currentPosition)
                } finally { exo.release() }
            }
        } finally {
            context.deleteSharedPreferences(prefix + "qingyin-playback")
            context.deleteSharedPreferences(prefix + "qingyin-playback-position")
        }
    }
}
