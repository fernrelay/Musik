package com.qingyin.a306player.ui.glass.liquid

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.BuildConfig
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.PodHomeActivity
import com.qingyin.a306player.R
import com.qingyin.a306player.ui.CoverTransition
import com.qingyin.a306player.ui.glass.CustomBackground
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SettingsAndTransitionsDeviceTest {
    private val i get()=InstrumentationRegistry.getInstrumentation()
    private fun settle(ms:Long=600){i.waitForIdleSync();SystemClock.sleep(ms)}
    private fun views(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap {views(v.getChildAt(it))}else emptyList()
    private fun nodes(n:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> = if(n==null)emptyList()else listOf(n)+(0 until n.childCount).flatMap {nodes(n.getChild(it))}
    private fun tree():List<AccessibilityNodeInfo>{if(android.os.Build.VERSION.SDK_INT>=34)i.uiAutomation.clearCache();return nodes(i.uiAutomation.rootInActiveWindow)}
    private fun click(label:String){
        // A freshly installed app can expose the preceding window until Compose
        // publishes semantics. Wait for the actual node instead of assuming a delay.
        var found:AccessibilityNodeInfo?=null
        val deadline=SystemClock.uptimeMillis()+5000
        while(found==null && SystemClock.uptimeMillis()<deadline) {
            found=tree().firstOrNull{it.text?.toString()==label || it.contentDescription?.toString()==label}
            if(found==null)SystemClock.sleep(100)
        }
        var n=found ?: error("Missing $label")
        repeat(6){if(n.isClickable){assertTrue(n.performAction(AccessibilityNodeInfo.ACTION_CLICK));return};n=n.parent?:error("Missing clickable parent $label")}
        error("Cannot click $label")
    }
    private fun capture(name:String):Bitmap {
        val b=requireNotNull(i.uiAutomation.takeScreenshot())
        val directory=File(i.targetContext.cacheDir,"liquid-reference").apply{mkdirs()}
        File(directory,"$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
        return b
    }
    @Test fun sharedCoverExpandsAndReturnsWithSafeForeground() {
        val home=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val monitor=i.addMonitor(NowPlayingActivity::class.java.name,null,false)
        var detail:NowPlayingActivity?=null
        try {
            settle(900)
            val source=Rect()
            val thumb=views(home.window.decorView).first {it.transitionName==CoverTransition.NAME}
            i.runOnMainSync { assertTrue(thumb.getGlobalVisibleRect(source)) }
            val down=SystemClock.uptimeMillis()
            for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,source.exactCenterX(),source.exactCenterY(),0)
                i.sendPointerSync(event);event.recycle()
            }
            detail=i.waitForMonitorWithTimeout(monitor,5000) as? NowPlayingActivity
            val player=requireNotNull(detail)
            settle(650)
            val target=Rect()
            i.runOnMainSync {
                assertEquals(source,player.intent.getParcelableExtra<Rect>("sleeveBounds"))
                assertTrue(player.findViewById<View>(R.id.albumArt).getGlobalVisibleRect(target))
                assertTrue(target.width()>source.width()*2)
                assertEquals("Origin hidden behind expanded cover",0f,thumb.alpha,0f)
                player.findViewById<View>(R.id.closeButton).performClick()
            }
            settle(650)
            i.runOnMainSync {assertTrue(player.isFinishing);assertEquals("Thumbnail restored",1f,thumb.alpha,0f)}
            assertTrue(tree().any{it.contentDescription?.toString()=="切换到资料库"})
        } finally {i.removeMonitor(monitor);i.runOnMainSync {if(detail?.isDestroyed==false) detail.finish();home.finish()}}
    }
    @Test fun settingsHaveNoSystemShortcutsAndAboutIsFloating() {
        val a=i.startActivitySync(Intent(i.targetContext,PodHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(1600);click("切换到设置");settle(900)
            capture("ambient-settings").recycle()
            assertFalse(tree().any{it.text?.toString() in listOf("Wi-Fi","蓝牙","系统设置","完整设置")})
            repeat(5){
                if(tree().none{it.text?.toString()=="关于 Musik"}) {
                    tree().firstOrNull{it.isScrollable}?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);settle(350)
                }
            }
            click("关于 Musik");settle(600)
            assertTrue(tree().any{it.text?.toString()=="版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）"})
            capture("ambient-about").recycle()
            click("关闭");settle()
            repeat(5){if(tree().none{it.text?.toString()=="背景"}) {tree().firstOrNull{it.isScrollable}?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);settle(250)}}
            click("背景"); settle(); click("选择图片")
            val pickerIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
            val pickerPackage = pickerIntent.resolveActivity(i.targetContext.packageManager)?.packageName
            val deadline = SystemClock.uptimeMillis() + 8000
            var opened = false
            while (!opened && SystemClock.uptimeMillis() < deadline) {
                val foreground = tree().firstOrNull()?.packageName?.toString()
                opened = foreground != null && foreground != i.targetContext.packageName &&
                    (foreground == pickerPackage || foreground.endsWith(".documentsui"))
                if (!opened) SystemClock.sleep(100)
            }
            assertTrue("System image picker must become the active window", opened)
            i.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);settle()
        } finally {i.runOnMainSync{a.finish()}}
    }
    @Test fun wallpaperImportIsBoundedPersistentAndResettable() {
        val context=i.targetContext
        val stored=File(context.filesDir,"musik-background.webp")
        val original=stored.takeIf{it.exists()}?.readBytes()
        val originalImage=CustomBackground.image.value
        val fixture=File(context.cacheDir,"wallpaper-test-fixture.png")
        try {
            val bitmap=Bitmap.createBitmap(3200,2000,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.rgb(36,120,160))}
            fixture.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
            runBlocking{CustomBackground.import(context,android.net.Uri.fromFile(fixture))}
            val decoded=android.graphics.BitmapFactory.decodeFile(stored.path)
            assertEquals(1600,decoded.width);assertEquals(1000,decoded.height)
            assertTrue(kotlin.math.abs(Color.green(decoded.getPixel(800,500))-120)<=3)
            assertTrue(stored.length()>0);assertNotNull(CustomBackground.image.value);decoded.recycle()
            runBlocking{CustomBackground.reset(context)}
            assertFalse(stored.exists());assertNull(CustomBackground.image.value)
        } finally {
            if(original==null)stored.delete()else stored.writeBytes(original)
            CustomBackground.image.value=originalImage
            fixture.delete()
        }
    }
}
