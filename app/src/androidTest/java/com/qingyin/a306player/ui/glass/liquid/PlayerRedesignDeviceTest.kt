package com.qingyin.a306player.ui.glass.liquid

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.R
import com.qingyin.a306player.playback.PlaybackService
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerRedesignDeviceTest {
    private val i get() = InstrumentationRegistry.getInstrumentation()
    private var fixtureController:com.google.common.util.concurrent.ListenableFuture<MediaController>?=null
    private var fixture:File?=null

    @org.junit.Before fun prepareQueueIfEmpty() {
        val future=MediaController.Builder(i.targetContext,SessionToken(i.targetContext,
            ComponentName(i.targetContext,PlaybackService::class.java))).buildAsync()
        fixtureController=future
        val controller=future.get(10,TimeUnit.SECONDS)
        var needsSong=false
        i.runOnMainSync {needsSong=controller.mediaItemCount==0}
        if(!needsSong) return
        val file=File.createTempFile("transport-", ".wav", i.targetContext.cacheDir)
        fixture=file
        val size=8000*2*10
        val header=java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(size+36).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size)
        file.outputStream().use {it.write(header.array());it.write(ByteArray(size))}
        i.runOnMainSync {
            controller.setMediaItem(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(file)))
            controller.pause();controller.prepare()
        }
        val end=SystemClock.uptimeMillis()+10000
        var ready=false
        while(!ready && SystemClock.uptimeMillis()<end) {
            i.runOnMainSync {ready=controller.duration>0}
            if(!ready) SystemClock.sleep(50)
        }
        assertTrue("Fixture has playable duration",ready)
    }
    @org.junit.After fun releaseFixture() {
        fixtureController?.let {future->i.runOnMainSync {
            if(fixture!=null && future.isDone) future.get().clearMediaItems()
            MediaController.releaseFuture(future)
        }}
        fixture?.delete()
    }
    private fun launch() = (i.startActivitySync(Intent(i.targetContext, NowPlayingActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as NowPlayingActivity).also { settle(1400) }
    private fun settle(ms: Long = 350) { i.waitForIdleSync(); SystemClock.sleep(ms) }
    private fun capture(name: String) {
        settle()
        val bitmap = requireNotNull(i.uiAutomation.takeScreenshot())
        val suffix = InstrumentationRegistry.getArguments().getString("captureSuffix", "")
        val directory = File(i.targetContext.cacheDir, "liquid-reference").apply { mkdirs() }
        File(directory, "$name$suffix.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }
    private fun descendants(v: View): List<View> = listOf(v) +
        if(v is ViewGroup) (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()
    private fun gesture(bar: View, from: Float, to: Float, cancelled: Boolean) {
        val start = SystemClock.uptimeMillis()
        listOf(Triple(MotionEvent.ACTION_DOWN,from,0L), Triple(MotionEvent.ACTION_MOVE,to,80L),
            Triple(if(cancelled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,to,150L)).forEach { (action,x,dt) ->
            val event = MotionEvent.obtain(start,start+dt,action,x,bar.height/2f,0)
            bar.dispatchTouchEvent(event); event.recycle()
        }
    }
    @Test fun seekPreviewCancelCommitAndKeyboardSemantics() {
        val a = launch()
        try { i.runOnMainSync {
            val host = a.findViewById<LiquidSeekBar>(R.id.positionSeekBar)
            val bar = descendants(host).filterIsInstance<SeekBar>().single()
            var commits = 0; var previews = 0; var cancellations = 0
            host.isEnabled = true; host.progress = 250
            host.onCancelled = { cancellations++ }
            host.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onProgressChanged(s: SeekBar,p: Int,user: Boolean) { if(user) previews++ }
                override fun onStopTrackingTouch(s: SeekBar) { commits++ }
            })
            gesture(bar,bar.width*.25f,bar.width*.8f,true)
            assertTrue(previews > 0); assertEquals(0,commits); assertEquals(1,cancellations)
            assertEquals("Cancelled gesture restores original thumb",250,host.progress)
            gesture(bar,bar.width*.25f,bar.width.toFloat(),false)
            assertEquals(1,commits); assertEquals(1000,host.progress)
            gesture(bar,bar.width*.8f,0f,false)
            assertEquals(2,commits); assertEquals(0,host.progress)
            bar.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT))
            assertTrue("Native keyboard progress remains available",host.progress > 0)
            val previous = host.progress
            host.isEnabled = false
            gesture(bar,0f,bar.width.toFloat(),false)
            assertEquals(previous,host.progress); assertEquals(2,commits)
        } } finally { i.runOnMainSync { a.finish() } }
    }
    @Test fun playerAndQueueLayoutKeepControlsVisibleAndBackStable() {
        val landscape = InstrumentationRegistry.getArguments().getString("forceLandscape") == "true"
        val day = InstrumentationRegistry.getArguments().getString("day") == "true"
        val oldTheme = com.qingyin.a306player.ui.UiAppearance.prefs(i.targetContext).getInt("theme",2)
        if (landscape) i.uiAutomation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
        if (day) i.runOnMainSync { com.qingyin.a306player.ui.UiAppearance.setTheme(i.targetContext,1) }
        val a = launch()
        try {
            i.runOnMainSync {
                if (landscape) assertEquals("Must actually test landscape",android.content.res.Configuration.ORIENTATION_LANDSCAPE,a.resources.configuration.orientation)
                if (day) assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_NO,a.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                listOf(R.id.closeButton,R.id.queueButton,R.id.playPauseButton,R.id.previousButton,R.id.nextButton,
                    R.id.lyricsButton,if(a.findViewById<View>(R.id.songMore)!=null) R.id.songMore else R.id.modeButton,R.id.positionSeekBar).forEach { id ->
                    val v = a.findViewById<View>(id)
                    val visible = Rect()
                    assertTrue("48dp height $id",v.height >= 48 * a.resources.displayMetrics.density - 1)
                    assertTrue("48dp width $id",v.width >= 48 * a.resources.displayMetrics.density - 1)
                    assertTrue(v.getGlobalVisibleRect(visible))
                    assertEquals("No vertical clipping $id",v.height,visible.height())
                }
                val title = a.findViewById<TextView>(R.id.playingTitle)
                val artist = a.findViewById<TextView>(R.id.playingArtist)
                assertTrue(title.isShown); assertTrue(artist.isShown)
                assertTrue("Native title has enough space for actual layout",title.layout.height <= title.height)
                val source = a.findViewById<TextView>(R.id.playingSource)
                if(source.isShown) assertTrue("Source and format lines must not clip at large font",source.layout.height <= source.height)
                val info = a.findViewById<View>(R.id.captionLabels)
                assertTrue("Caption fits artwork",info.height + 24*a.resources.displayMetrics.density <= a.findViewById<View>(R.id.coverStage).height)
            }
            capture("player-final")
            i.runOnMainSync { a.findViewById<View>(R.id.queueButton).performClick() }
            settle()
            i.runOnMainSync {
                val list = a.findViewById<RecyclerView>(R.id.playerQueueList)
                assertNotNull("Real queue panel integrated",list)
                assertTrue(list.isShown)
                assertTrue("Real current queue has entries",requireNotNull(list.adapter).itemCount > 0)
            }
            capture("queue-final")
            i.runOnMainSync {
                descendants(a.window.decorView).filterIsInstance<TextView>().first { it.text == "清空队列" }.performClick()
            }
            settle()
            // Back from the destructive confirmation does not clear or jump past the queue.
            i.runOnMainSync { a.onBackPressed() }
            settle()
            i.runOnMainSync { assertTrue(a.findViewById<RecyclerView>(R.id.playerQueueList).isShown); a.onBackPressed() }
            settle()
            i.runOnMainSync { assertTrue(a.findViewById<View>(R.id.albumArt).isShown); assertFalse(a.isFinishing) }
        } finally {
            i.runOnMainSync { a.finish(); if(day) com.qingyin.a306player.ui.UiAppearance.setTheme(i.targetContext,oldTheme) }
            if(landscape) i.uiAutomation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        }
    }
    @Test fun nativeLiquidSeekReachesExistingMediaControllerAndRestoresPosition() {
        val future = MediaController.Builder(i.targetContext,SessionToken(i.targetContext,
            ComponentName(i.targetContext,PlaybackService::class.java))).buildAsync()
        val controller = future.get(10,TimeUnit.SECONDS)
        var position = 0L; var wasPlaying = false; var duration = 0L
        i.runOnMainSync { position=controller.currentPosition; wasPlaying=controller.isPlaying; duration=controller.duration; controller.pause() }
        val a = launch()
        try {
            assertTrue("Real loaded track has duration",duration > 0)
            i.runOnMainSync {
                val host = a.findViewById<LiquidSeekBar>(R.id.positionSeekBar)
                val bar = descendants(host).filterIsInstance<SeekBar>().single()
                gesture(bar,bar.width*.4f,bar.width*.7f,false)
            }
            settle(700)
            i.runOnMainSync {
                val host = a.findViewById<LiquidSeekBar>(R.id.positionSeekBar)
                assertTrue("Real player moves to selected position",controller.currentPosition > duration/2)
                val before = controller.currentPosition
                val bar = descendants(host).filterIsInstance<SeekBar>().single()
                gesture(bar,bar.width*.7f,bar.width*.2f,true)
                assertEquals("Cancel must not seek the real player",before,controller.currentPosition)
            }
        } finally {
            i.runOnMainSync { controller.seekTo(position); if(wasPlaying) controller.play(); a.finish(); MediaController.releaseFuture(future) }
        }
    }
}
