package com.qingyin.a306player.ui.glass.liquid

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.PodHomeActivity
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.R
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Exercises the actual installed root, actual accessibility actions and rendered pixels. */
class HomePagesDeviceTest {
    private val i get() = InstrumentationRegistry.getInstrumentation()
    private fun settle(ms: Long=600) { i.waitForIdleSync(); SystemClock.sleep(ms) }
    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if(n==null) emptyList() else
        listOf(n)+(0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun tab(label:String): AccessibilityNodeInfo {
        // Android's Compose accessibility bridge exposes the label in a child
        // and the Tab role/selection/click on its parent. Inspect the real role
        // rather than requiring unrelated attributes to share one XML node.
        var found: AccessibilityNodeInfo?=null
        val deadline=SystemClock.uptimeMillis()+5000
        while(found==null && SystemClock.uptimeMillis()<deadline) {
            // UiAutomation keeps stale parent nodes across Compose page changes.
            // Refresh the test client's cache, never the app's stored data.
            if(android.os.Build.VERSION.SDK_INT>=34) i.uiAutomation.clearCache()
            found=nodes(i.uiAutomation.rootInActiveWindow)
                .firstOrNull {it.contentDescription?.toString()=="切换到$label"}
            if(found==null) SystemClock.sleep(100)
        }
        var n=found ?: error("Missing accessible root tab label: $label")
        repeat(4) {
            if(n.isClickable || n.isSelected) return n
            n=n.parent ?: error("Missing tab action/selection parent: $label")
        }
        error("Missing tab action/selection: $label")
    }
    private fun capture(name:String): Bitmap {
        val image=requireNotNull(i.uiAutomation.takeScreenshot())
        val suffix=InstrumentationRegistry.getArguments().getString("captureSuffix","")
        val dir=File(i.targetContext.cacheDir,"liquid-reference").apply {mkdirs()}
        File(dir,"$name$suffix.png").outputStream().use {image.compress(Bitmap.CompressFormat.PNG,100,it)}
        return image
    }
    private fun pointer(action:Int,x:Float,y:Float,down:Long) {
        val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        i.sendPointerSync(e);e.recycle()
    }
    @Test fun fourPagesUseDockIgnoreContentSwipeAndKeepState() {
        val a=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1500)
            val labels=listOf("主页","资料库","搜索","设置")
            // Jump 0 -> 3 first: catches pager/selector feedback that stops at intermediate pages.
            listOf(3,0,1,2,3).forEach { index ->
                assertTrue(tab(labels[index]).performAction(AccessibilityNodeInfo.ACTION_CLICK));settle(1000)
                capture("home-page-$index").recycle()
                assertTrue("Selected exact requested page ${labels[index]}; selected=${labels.filter {tab(it).isSelected}}",tab(labels[index]).isSelected)
                labels.forEachIndexed { n,label ->
                    val node=tab(label);val bounds=Rect();node.getBoundsInScreen(bounds)
                    assertEquals(n==index,node.isSelected)
                    assertTrue("Tab height >=48dp",bounds.height()>=48*a.resources.displayMetrics.density-1)
                }
            }
            // Finger drags the selected liquid lens from Settings to Library.
            val from=Rect();tab("设置").getBoundsInScreen(from)
            val to=Rect();tab("资料库").getBoundsInScreen(to)
            val t=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,from.exactCenterX(),from.exactCenterY(),t)
            repeat(12) { step ->
                pointer(MotionEvent.ACTION_MOVE,from.exactCenterX()+(to.exactCenterX()-from.exactCenterX())*(step+1)/12f,from.exactCenterY(),t)
                SystemClock.sleep(25)
            }
            capture("home-dock-drag").recycle()
            pointer(MotionEvent.ACTION_UP,to.exactCenterX(),to.exactCenterY(),t);settle(1100)
            assertTrue("Dragging actual selected lens selects Library",tab("资料库").isSelected)
            // User explicitly disabled content swipes: only the dock changes tabs.
            val w=a.resources.displayMetrics.widthPixels.toFloat()
            val y=from.top*.55f;val s=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,w*.85f,y,s)
            repeat(16) {step->pointer(MotionEvent.ACTION_MOVE,w*(.85f-.70f*(step+1)/16f),y,s);SystemClock.sleep(18)}
            pointer(MotionEvent.ACTION_UP,w*.15f,y,s);settle(1100)
            assertTrue("Content swipe does not change Library tab",tab("资料库").isSelected)
            val detail=i.startActivitySync(Intent(i.targetContext,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            settle();i.runOnMainSync {detail.finish()};settle(1100)
            assertTrue("Returning from detail keeps current root page",tab("资料库").isSelected)
        } finally {i.runOnMainSync {a.finish()}}
    }
    @Test fun roundControlPressDoesNotPaintRectangularCorners() {
        val a=i.startActivitySync(Intent(i.targetContext,NowPlayingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1300)
            val r=Rect()
            i.runOnMainSync {a.findViewById<View>(R.id.queueButton).getGlobalVisibleRect(r)}
            val idle=capture("round-control-idle");val t=SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN,r.exactCenterX(),r.exactCenterY(),t);settle(220)
            val pressed=capture("round-control-pressed")
            pointer(MotionEvent.ACTION_CANCEL,r.exactCenterX(),r.exactCenterY(),t)
            var difference=0L;var samples=0
            val edge=(r.width()*.12f).toInt().coerceAtLeast(2)
            for(x in 2 until edge) for(y in 2 until edge) {
                listOf(r.left+x to r.top+y,r.right-1-x to r.top+y,r.left+x to r.bottom-1-y,r.right-1-x to r.bottom-1-y).forEach {(px,py)->
                    val p=idle.getPixel(px,py);val q=pressed.getPixel(px,py)
                    difference+=abs(Color.red(p)-Color.red(q))+abs(Color.green(p)-Color.green(q))+abs(Color.blue(p)-Color.blue(q));samples+=3
                }
            }
            assertTrue("Corners outside circular material remain background: ${difference.toDouble()/samples}",difference.toDouble()/samples<3.0)
            idle.recycle();pressed.recycle()
        } finally {i.runOnMainSync {a.finish()}}
    }
}
