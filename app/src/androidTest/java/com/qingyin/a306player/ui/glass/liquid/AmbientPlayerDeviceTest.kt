package com.qingyin.a306player.ui.glass.liquid

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.PodHomeActivity
import com.qingyin.a306player.R
import com.qingyin.a306player.data.MusicLibraryDatabase
import com.qingyin.a306player.playback.PlaybackMediaItem
import com.qingyin.a306player.playback.PlaybackService
import com.qingyin.a306player.ui.glass.AnimatedLyricLine
import com.qingyin.a306player.ui.glass.artworkHasLightCaption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AmbientPlayerDeviceTest {
    private val i get()=InstrumentationRegistry.getInstrumentation()
    private fun settle(ms:Long=600) {i.waitForIdleSync();SystemClock.sleep(ms)}
    private fun descendants(v:View):List<View> = listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap {descendants(v.getChildAt(it))} else emptyList()
    private fun capture(name:String):Bitmap {
        val bitmap=requireNotNull(i.uiAutomation.takeScreenshot())
        val directory=File(i.targetContext.cacheDir,"liquid-reference").apply {mkdirs()}
        File(directory,"$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        return bitmap
    }
    private fun pointer(action:Int,x:Float,y:Float,t:Long) {
        val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),action,x,y,0);i.sendPointerSync(e);e.recycle()
    }
    private fun swipe(r:Rect,up:Boolean,cancel:Boolean=false) {
        val x=r.exactCenterX();val from=r.top+r.height()*(if(up) .62f else .22f)
        val to=r.top+r.height()*(if(up) .22f else .62f);val t=SystemClock.uptimeMillis()
        pointer(MotionEvent.ACTION_DOWN,x,from,t)
        repeat(16) {n->pointer(MotionEvent.ACTION_MOVE,x,from+(to-from)*(n+1)/16,t);SystemClock.sleep(20)}
        pointer(if(cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,x,to,t);settle(700)
    }
    @Test fun croppedArtworkContrastUsesVisiblePixels() {
        val b=Bitmap.createBitmap(400,400,Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.WHITE);assertTrue(artworkHasLightCaption(b,400,400))
        b.eraseColor(Color.BLACK);assertFalse(artworkHasLightCaption(b,400,400))
        b.eraseColor(Color.WHITE)
        android.graphics.Canvas(b).drawRect(100f,0f,300f,400f,android.graphics.Paint().apply {color=Color.BLACK})
        assertFalse("Portrait crop is entirely black despite white outer margins",artworkHasLightCaption(b,100,400))
        assertTrue("Wide crop exposes white side margins",artworkHasLightCaption(b,400,100))
        b.recycle()
    }
    @Test fun artworkEdgesBlendIntoActualPage() {
        val a=i.startActivitySync(Intent(i.targetContext,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1800)
            val r=Rect()
            i.runOnMainSync {a.findViewById<View>(R.id.albumArt).apply {getGlobalVisibleRect(r);visibility=View.INVISIBLE}}
            settle();val base=capture("ambient-edge-background")
            i.runOnMainSync {a.findViewById<View>(R.id.albumArt).visibility=View.VISIBLE}
            settle(700);val art=capture("ambient-edge-visible")
            fun difference(x:Int,y:Int):Int {
                val b=base.getPixel(x,y);val c=art.getPixel(x,y)
                return abs(Color.red(b)-Color.red(c))+abs(Color.green(b)-Color.green(c))+abs(Color.blue(b)-Color.blue(c))
            }
            var edge=0L;var count=0
            for(x in r.left until r.right step 3) {edge+=difference(x,r.top)+difference(x,r.bottom-1);count+=6}
            for(y in r.top until r.bottom step 3) {edge+=difference(r.left,y)+difference(r.right-1,y);count+=6}
            assertTrue("No abrupt rectangular boundary against actual page",edge.toDouble()/count<3.0)
            assertTrue("Artwork is visibly present inside feathered edges",difference(r.centerX(),r.centerY())>24)
            base.recycle();art.recycle()
        } finally {i.runOnMainSync {a.finish()}}
    }
    @Test fun statusGoneAndThumbOnlyDuringDrag() {
        val a=i.startActivitySync(Intent(i.targetContext,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1800)
            val r=Rect();lateinit var bar:SeekBar
            i.runOnMainSync {
                assertTrue(descendants(a.window.decorView).none {it.javaClass.name == "com.qingyin.a306player.ui.PodStatusBar"})
                val host=a.findViewById<LiquidSeekBar>(R.id.positionSeekBar)
                bar=descendants(host).filterIsInstance<SeekBar>().single()
                host.isEnabled=true;host.progress=500;bar.getGlobalVisibleRect(r)
            }
            settle();val idle=capture("ambient-player-idle")
            val x=r.exactCenterX();val y=r.exactCenterY();val t=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,x,y,t);pointer(MotionEvent.ACTION_MOVE,x+2,y,t);settle(300)
            val drag=capture("ambient-player-drag")
            pointer(MotionEvent.ACTION_CANCEL,x,y,t);settle(350)
            val released=capture("ambient-player-release")
            val d=a.resources.displayMetrics.density
            var changed=0L;var restored=0L;var count=0
            // Above the thin track, inside the 40x28dp thumb: no progress-line pixels.
            for(px in (x-12*d).toInt()..(x+12*d).toInt() step 2) for(py in (y-11*d).toInt()..(y-6*d).toInt() step 2) {
                val v=idle.getPixel(px,py);val w=drag.getPixel(px,py);val z=released.getPixel(px,py)
                changed+=abs(Color.red(v)-Color.red(w))+abs(Color.green(v)-Color.green(w))+abs(Color.blue(v)-Color.blue(w))
                restored+=abs(Color.red(v)-Color.red(z))+abs(Color.green(v)-Color.green(z))+abs(Color.blue(v)-Color.blue(z));count+=3
            }
            assertTrue("Glass visibly appears during tracking",changed.toDouble()/count>2)
            assertTrue("Glass disappears after cancellation",restored.toDouble()/count<1.5)
            idle.recycle();drag.recycle();released.recycle()
        } finally {i.runOnMainSync {a.finish()}}
    }
    @Test fun coverGesturesUseActualControllerAndCancelDoesNotSkip() {
        val future=MediaController.Builder(i.targetContext,SessionToken(i.targetContext,ComponentName(i.targetContext,PlaybackService::class.java))).buildAsync()
        val player=future.get(10,TimeUnit.SECONDS)
        var saved=emptyList<MediaItem>();var savedIndex=0;var position=0L;var playing=false;var shuffle=false;var repeat=0
        i.runOnMainSync {
            saved=(0 until player.mediaItemCount).map(player::getMediaItemAt);savedIndex=player.currentMediaItemIndex
            position=player.currentPosition;playing=player.isPlaying;shuffle=player.shuffleModeEnabled;repeat=player.repeatMode;player.pause()
        }
        val tracks=runBlocking {MusicLibraryDatabase.get(i.targetContext).localTrackDao().all().filter {it.readable}.take(2)}
        var a:android.app.Activity?=null
        try {
            assertEquals("Requires two existing readable emulator tracks",2,tracks.size)
            i.runOnMainSync {player.shuffleModeEnabled=false;player.repeatMode=0;player.setMediaItems(tracks.map(PlaybackMediaItem::fromTrack),0,0);player.prepare()}
            a=i.startActivitySync(Intent(i.targetContext,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settle(1800)
            val r=Rect();i.runOnMainSync {a!!.findViewById<View>(R.id.albumArt).getGlobalVisibleRect(r)}
            swipe(r,true,true);i.runOnMainSync {assertEquals(0,player.currentMediaItemIndex)}
            swipe(r,true);i.runOnMainSync {assertEquals("Cover up selects next track",1,player.currentMediaItemIndex)}
            swipe(r,false);i.runOnMainSync {assertEquals("Cover down selects previous track",0,player.currentMediaItemIndex)}
            i.runOnMainSync {a!!.finish()}
            a=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));settle(1600)
            if(android.os.Build.VERSION.SDK_INT>=34) i.uiAutomation.clearCache()
            fun nodes(n:android.view.accessibility.AccessibilityNodeInfo?):List<android.view.accessibility.AccessibilityNodeInfo> = if(n==null) emptyList() else listOf(n)+(0 until n.childCount).flatMap {nodes(n.getChild(it))}
            val root=nodes(i.uiAutomation.rootInActiveWindow)
            assertFalse("Detached transport row removed",root.any {it.text?.toString()=="播放详情"})
            val cover=requireNotNull(root.firstOrNull {it.contentDescription?.toString()=="专辑封面，打开播放页"})
            cover.getBoundsInScreen(r);swipe(r,true)
            i.runOnMainSync {assertEquals("Home cover gesture also reaches shared player",1,player.currentMediaItemIndex)}
            capture("ambient-home-gesture").recycle()
        } finally {
            i.runOnMainSync {
                a?.finish();player.setMediaItems(saved,savedIndex.coerceAtLeast(0),position)
                player.shuffleModeEnabled=shuffle;player.repeatMode=repeat
                if(saved.isNotEmpty()) player.prepare();if(playing) player.play();MediaController.releaseFuture(future)
            }
        }
    }
    @Test fun lyricLineAnimatesAndSettlesWithoutLooping() {
        val a=i.startActivitySync(Intent(i.targetContext,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var line:AnimatedLyricLine
        try {
            settle(1200)
            i.runOnMainSync {
                a.findViewById<View>(R.id.lyricsButton).performClick()
                val stage=a.findViewById<LinearLayout>(R.id.lyricsStage)
                line=AnimatedLyricLine(a).apply {text="动画测试行（非真实歌词）";textSize=19f}
                stage.addView(line,0,LinearLayout.LayoutParams(-1,140));line.setActive(false,false)
            }
            settle(150)
            val restingAlpha = line.alpha
            val restingScale = line.scaleX
            i.runOnMainSync { line.setActive(true,true) }
            SystemClock.sleep(90)
            i.runOnMainSync { assertTrue("Intermediate emphasis", line.alpha > restingAlpha && line.alpha < 1f) }
            settle(500)
            i.runOnMainSync {
                assertEquals(1f, line.alpha, .001f)
                assertEquals("Active text fits its measured layout", 1f, line.scaleX, .001f)
                line.setActive(false,true)
            }
            settle(500)
            i.runOnMainSync {
                assertEquals(restingAlpha, line.alpha, .001f)
                assertEquals(restingScale, line.scaleX, .001f)
            }
        } finally {i.runOnMainSync {a.finish()}}
    }
}
