package com.qingyin.a306player.ui.glass.liquid

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.R
import com.qingyin.a306player.diagnostics.PlaybackExtras
import com.qingyin.a306player.playback.PlaybackService
import com.qingyin.a306player.ui.CoverTransition
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

class LyricPlaybackDeviceTest {
    @Test fun timedLyricsExpandAndRestoreTransport() {
        val i = InstrumentationRegistry.getInstrumentation()
        val ctx = i.targetContext
        val future = MediaController.Builder(ctx, SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java)))
            .setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync()
        val player = future.get(12, TimeUnit.SECONDS)
        var idle = false
        i.runOnMainSync { idle = player.mediaItemCount == 0 }
        if (!idle) { i.runOnMainSync { MediaController.releaseFuture(future) }; assumeTrue("Requires empty test queue", false) }
        val audio = File.createTempFile("lyric-motion", ".wav", ctx.cacheDir)
        val lrc = File.createTempFile("lyric-motion", ".lrc", ctx.cacheDir)
        val data = ByteBuffer.allocate(44 + 16000 * 20).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()); data.putInt(data.capacity() - 8); data.put("WAVEfmt ".toByteArray())
        data.putInt(16); data.putShort(1); data.putShort(1); data.putInt(8000); data.putInt(16000)
        data.putShort(2); data.putShort(16); data.put("data".toByteArray()); data.putInt(data.capacity() - 44)
        audio.writeBytes(data.array())
        lrc.writeText("[00:00.00]<00:00.00>微风<00:01.10>吹过窗台\n[00:02.50]By fourteen they placed him in charge of a trading charter\n[00:05.00]沿着晚风的方向\n[00:07.50]听见海浪的回声\n[00:10.00]夜空渐渐明亮\n[00:13.00]再唱一遍")
        val id = Uri.fromFile(audio).toString()
        val item = MediaItem.Builder().setMediaId(id).setUri(id).setMediaMetadata(MediaMetadata.Builder()
            .setTitle("晚风").setArtist("动效测试").setExtras(Bundle().apply {
                putString(PlaybackExtras.LYRIC_URI, Uri.fromFile(lrc).toString())
            }).build()).build()
        val a = i.startActivitySync(Intent(ctx, NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var recording: android.os.ParcelFileDescriptor? = null
        try {
            i.runOnMainSync {
                player.setMediaItem(item); player.prepare()
            }
            val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.lyricList)
            val deadline = SystemClock.uptimeMillis() + 9000
            var loaded = false
            while (!loaded && SystemClock.uptimeMillis() < deadline) {
                i.runOnMainSync { loaded = list.adapter?.itemCount == 6 && player.playbackState == androidx.media3.common.Player.STATE_READY }
                SystemClock.sleep(100)
            }
            assertTrue("Real media and timed sidecar loaded", loaded)
            if (InstrumentationRegistry.getArguments().getString("captureUi") == "true") {
                recording = i.uiAutomation.executeShellCommand("screenrecord --size 576x1280 --bit-rate 2500000 --time-limit 12 /data/local/tmp/musik-v8-lyrics.mp4")
                SystemClock.sleep(650)
            }
            i.runOnMainSync { player.play(); a.findViewById<View>(R.id.lyricsButton).performClick() }
            SystemClock.sleep(700)
            i.runOnMainSync {
                assertTrue(a.findViewById<View>(R.id.albumArt).scaleX in .08f.. .45f)
                assertTrue(list.isShown); assertTrue(a.findViewById<View>(R.id.musicVolume).isShown)
            }
            SystemClock.sleep(5400)
            i.runOnMainSync {
                assertTrue("Playback clock advances", player.currentPosition > 4800)
                assertFalse("Transport fades away", a.findViewById<View>(R.id.playPauseButton).isShown)
            }
            val down = SystemClock.uptimeMillis()
            val xy = IntArray(2)
            val handle = a.findViewById<View>(R.id.closeButton)
            i.runOnMainSync { handle.getLocationOnScreen(xy) }
            // A touch in the empty header margin wakes the transport without seeking.
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val e = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 8f, xy[1] + 5f, 0)
                i.sendPointerSync(e); e.recycle()
            }
            SystemClock.sleep(450)
            i.runOnMainSync {
                assertTrue(a.findViewById<View>(R.id.musicVolume).isShown)
                a.findViewById<View>(R.id.lyricsButton).performClick()
            }
            SystemClock.sleep(600)
            i.runOnMainSync {
                assertEquals(1f, a.findViewById<View>(R.id.albumArt).scaleX, .001f)
                assertFalse(list.isShown)
            }
            if (recording != null) SystemClock.sleep(4800)
            // Pause on a wrapped lyric. Disabling edge fades must not brighten its interior.
            i.runOnMainSync {
                player.pause(); player.seekTo(4850)
                a.findViewById<View>(R.id.lyricsButton).performClick()
            }
            SystemClock.sleep(1200)
            val bounds=android.graphics.Rect()
            i.runOnMainSync {
                val row=list.findViewHolderForAdapterPosition(1)?.itemView as android.widget.TextView
                assertTrue("Fixture wraps to multiple display lines",row.lineCount>=2)
                assertTrue(row.getGlobalVisibleRect(bounds))
            }
            val faded=requireNotNull(i.uiAutomation.takeScreenshot())
            val captures=File(ctx.cacheDir,"liquid-reference").apply {mkdirs()}
            File(captures,"wrapped-lyric.png").outputStream().use {faded.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
            i.runOnMainSync {list.isVerticalFadingEdgeEnabled=false;list.invalidate()}
            SystemClock.sleep(200)
            val plain=requireNotNull(i.uiAutomation.takeScreenshot())
            var brightened=0;var strokes=0
            for(y in bounds.top until bounds.bottom step 2) for(x in bounds.left until bounds.right step 2) {
                val reference=Color.red(plain.getPixel(x,y))
                if(reference>185) {
                    strokes++
                    if(reference-Color.red(faded.getPixel(x,y))>24) brightened++
                }
            }
            faded.recycle(); plain.recycle()
            assertTrue("Rendered lyric contains readable text",strokes>100)
            assertTrue("Fade crossed the active lyric: $brightened of $strokes bright samples",brightened<strokes/50)

        } finally {
            recording?.close()
            i.runOnMainSync { player.pause(); player.stop(); player.clearMediaItems(); a.finish(); MediaController.releaseFuture(future) }
            audio.delete(); lrc.delete()
        }
    }
}
