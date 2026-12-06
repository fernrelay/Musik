package com.qingyin.a306player.library

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.PodHomeActivity
import com.qingyin.a306player.data.LocalTrackEntity
import com.qingyin.a306player.data.MusicLibraryDatabase
import com.qingyin.a306player.playback.PlaybackMediaItem
import com.qingyin.a306player.playback.PlaybackService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class LibraryManagementTest {
    private val i get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = i.targetContext
    private fun fixture(id:String) = LocalTrackEntity("content://fixture/$id","test",id,id,id,"flac",id,"artist","album",
        "FLAC",44100,16,2,null,20_000,null,null,100,0,1,true,null)

    @Test fun filteredMoveSurvivesRescanAndRemovalClearsOnlyOneRank() = runBlocking {
        val db=Room.inMemoryDatabaseBuilder(ctx,MusicLibraryDatabase::class.java).build()
        try {
            val dao=db.localTrackDao()
            val rows=listOf("A","B","C","D").map(::fixture)
            dao.upsertAll(rows)
            dao.moveWithin(setOf(rows[0].documentUri,rows[2].documentUri),rows[2].documentUri,rows[0].documentUri)
            dao.upsertAll(rows.map { it.copy(scanGeneration=2) } + fixture("E"))
            assertEquals(listOf("C","B","A","D","E"),dao.observeAll().first().map {it.title})
            dao.removeFromLibrary(rows[1].documentUri)
            assertEquals(listOf("C","A","D","E"),dao.observeAll().first().map {it.title})
            dao.upsertAll(listOf(rows[1]))
            assertNull(dao.rankedUris().single {it.documentUri==rows[1].documentUri}.position)
        } finally {db.close()}
    }

    @Test fun explicitNextAdvancesAtEndOfRepeatOneAndRestoresLoop() {
        // Short silent PCM fixture. Exercise ExoPlayer's real end-of-media event.
        val wav=java.io.File.createTempFile("play-next-", ".wav", ctx.cacheDir)
        val n=16_000
        val bytes=java.nio.ByteBuffer.allocate(44+n).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36+n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(n)
        wav.writeBytes(bytes.array())
        lateinit var exo:androidx.media3.exoplayer.ExoPlayer
        val advanced=java.util.concurrent.CountDownLatch(1)
        try {
            i.runOnMainSync {
                exo=androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build()
                exo.volume=0f
                val first=MediaItem.Builder().setUri(android.net.Uri.fromFile(wav)).setMediaId("first").build()
                exo.addListener(object:Player.Listener {
                    override fun onMediaItemTransition(item:MediaItem?,reason:Int) {
                        com.qingyin.a306player.playback.LocalPlayNext.onTransition(exo,item,reason)
                        if(item?.mediaId=="second") advanced.countDown()
                    }
                })
                exo.setMediaItem(first)
                exo.repeatMode=Player.REPEAT_MODE_ONE
                com.qingyin.a306player.playback.LocalPlayNext.enqueue(exo,first.buildUpon().setMediaId("second").build())
                exo.prepare();exo.play()
            }
            assertTrue("Next item plays after automatic repeat transition",advanced.await(8,TimeUnit.SECONDS))
            SystemClock.sleep(1400)
            i.runOnMainSync {
                assertEquals(Player.REPEAT_MODE_ONE,exo.repeatMode)
                assertEquals("second",exo.currentMediaItem?.mediaId)
            }
        } finally {i.runOnMainSync {exo.release()};wav.delete()}
    }

    @Test fun albumInsertKeepsAlbumOrderWithShuffleAndExistingQueueEntries() {
        val queue=com.qingyin.a306player.playback.LocalPlayNext
        i.runOnMainSync {
            val exo=androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build()
            try {
                fun item(id:String)=MediaItem.Builder().setMediaId(id).setUri("content://fixture/$id").build()
                exo.setMediaItems(listOf(item("playing"),item("later"),item("a")))
                exo.shuffleModeEnabled=true
                val batch=queue.decode(queue.arguments(listOf(item("a"),item("b"),item("c"))))
                queue.enqueue(exo,batch)
                assertEquals(listOf("playing","a","b","c","later"),(0 until exo.mediaItemCount).map {exo.getMediaItemAt(it).mediaId})
                for (title in listOf("a","b","c")) {
                    exo.seekToNextMediaItem()
                    assertEquals(title,exo.currentMediaItem?.mediaId)
                }
            } finally {exo.release()}
        }
    }

    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> =
        if(n==null) emptyList() else listOf(n)+(0 until n.childCount).flatMap {nodes(n.getChild(it))}
    private fun bounds(label:String):Rect {
        val until=SystemClock.uptimeMillis()+5000
        do {
            if(android.os.Build.VERSION.SDK_INT>=34) i.uiAutomation.clearCache()
            val n=nodes(i.uiAutomation.rootInActiveWindow).firstOrNull {it.text?.toString()==label || it.contentDescription?.toString()==label}
            if(n!=null) return Rect().also(n::getBoundsInScreen)
            SystemClock.sleep(100)
        } while(SystemClock.uptimeMillis()<until)
        error("Missing accessible control: $label")
    }
    private fun event(action:Int,x:Float,y:Float,down:Long) {
        val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        i.sendPointerSync(e);e.recycle()
    }
    private fun gesture(x:Float,y:Float,dx:Float=0f,dy:Float=0f,hold:Boolean=false) {
        val down=SystemClock.uptimeMillis()
        event(MotionEvent.ACTION_DOWN,x,y,down)
        if(hold) SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout()+200L)
        repeat(12) {n ->
            event(MotionEvent.ACTION_MOVE,x+dx*(n+1)/12,y+dy*(n+1)/12,down)
            SystemClock.sleep(16)
        }
        event(MotionEvent.ACTION_UP,x+dx,y+dy,down)
        SystemClock.sleep(500)
    }
    private fun tap(label:String) {val r=bounds(label);gesture(r.exactCenterX(),r.exactCenterY())}
    @Test fun installedGesturesOrderAndQueue() {
        val dao=MusicLibraryDatabase.get(ctx).localTrackDao()
        val tracks=runBlocking {dao.observeAll().first()}
        require(tracks.size>=3 && tracks.take(3).all {it.readable})
        val a=i.startActivitySync(Intent(ctx,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val future=MediaController.Builder(ctx,SessionToken(ctx,ComponentName(ctx,PlaybackService::class.java))).buildAsync()
        val player=future.get(10,TimeUnit.SECONDS)
        var oldQueue=emptyList<MediaItem>();var oldIndex=0;var oldPosition=0L;var oldPlaying=false
        var oldShuffle=false;var oldRepeat=0;var captured=false
        try {
            i.runOnMainSync {
                oldQueue=(0 until player.mediaItemCount).map { idx ->
                    val item=player.getMediaItemAt(idx)
                    if(item.localConfiguration!=null) item else tracks.firstOrNull {it.documentUri==item.mediaId}
                        ?.let(PlaybackMediaItem::fromTrack) ?: error("Unrestorable queue; skip interaction")
                }
                oldIndex=player.currentMediaItemIndex;oldPosition=player.currentPosition
                oldPlaying=player.playWhenReady;oldShuffle=player.shuffleModeEnabled;oldRepeat=player.repeatMode
                captured=true
                player.pause()
                player.setMediaItems(tracks.take(3).map(PlaybackMediaItem::fromTrack),0,0)
                player.prepare();player.shuffleModeEnabled=true;player.repeatMode=Player.REPEAT_MODE_ALL
            }
            SystemClock.sleep(1000);tap("切换到音乐库");tap("本地管理")
            val source=bounds(tracks[0].title)
            val dest=bounds(tracks[1].title)
            gesture(source.exactCenterX(),source.exactCenterY(),dy=dest.exactCenterY()-source.exactCenterY(),hold=true)
            assertEquals(listOf(tracks[1],tracks[0]),runBlocking {dao.observeAll().first()}.take(2))
            val r=bounds(tracks[2].title)
            gesture(r.exactCenterX(),r.exactCenterY(),dx=100*a.resources.displayMetrics.density)
            i.runOnMainSync {
                assertEquals(tracks[0].documentUri,player.currentMediaItem?.mediaId)
                assertFalse(player.playWhenReady)
                assertTrue(player.shuffleModeEnabled)
                assertEquals(tracks[2].documentUri,player.getMediaItemAt(player.nextMediaItemIndex).mediaId)
                assertEquals(tracks[2].documentUri,player.getMediaItemAt(player.currentMediaItemIndex+1).mediaId)
                assertEquals(3,player.mediaItemCount)
            }
            val song=bounds(tracks[1].title)
            val down=SystemClock.uptimeMillis()
            event(MotionEvent.ACTION_DOWN,song.exactCenterX(),song.exactCenterY(),down)
            try { bounds("歌曲选项") } finally {
                event(MotionEvent.ACTION_UP,song.exactCenterX(),song.exactCenterY(),down)
            }
            tap("歌曲文件属性");bounds(tracks[1].fileName)
            tap("关闭");tap("从音乐库移除");bounds("确认移除");tap("取消")
            assertNotNull(runBlocking {dao.find(tracks[1].documentUri)})
            tap("查看歌曲所在的专辑");bounds(tracks[1].title)
        } finally {
            runBlocking {
                if(dao.rankedUris().firstOrNull()?.documentUri==tracks[1].documentUri)
                    dao.moveWithin(tracks.map {it.documentUri}.toSet(),tracks[0].documentUri,tracks[1].documentUri)
            }
            i.runOnMainSync {
                if(captured) {
                    if(oldQueue.isEmpty()) player.clearMediaItems() else {
                        player.setMediaItems(oldQueue,oldIndex.coerceIn(oldQueue.indices),oldPosition);player.prepare()
                    }
                    player.shuffleModeEnabled=oldShuffle;player.repeatMode=oldRepeat;player.playWhenReady=oldPlaying
                }
                a.finish()
                MediaController.releaseFuture(future)
            }
        }
    }
}
