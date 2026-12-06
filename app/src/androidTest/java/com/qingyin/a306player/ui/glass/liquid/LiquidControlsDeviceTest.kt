package com.qingyin.a306player.ui.glass.liquid

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.test.platform.app.InstrumentationRegistry
import com.qingyin.a306player.NowPlayingActivity
import com.qingyin.a306player.R
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Real layout/click regression: wrappers must preserve bindings and hidden lyrics. */
class LiquidControlsDeviceTest {
    @Test fun playerControlsKeepSizeClickAndHiddenState() {
        val i = InstrumentationRegistry.getInstrumentation()
        val a = i.startActivitySync(Intent(i.targetContext, NowPlayingActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            i.waitForIdleSync(); SystemClock.sleep(900)
            i.runOnMainSync {
                listOf(R.id.closeButton, R.id.queueButton, R.id.previousButton,
                    R.id.playPauseButton, R.id.nextButton, R.id.lyricsButton).forEach { id ->
                    val v = a.findViewById<View>(id)
                    assertTrue("Control has 48dp height: $id", v.height >= 48 * a.resources.displayMetrics.density - 1)
                    assertTrue("Control is visible: $id", v.isShown)
                    if (id != R.id.lyricsButton) assertNull("Opaque legacy fill removed", v.background)
                }
                val follow = a.findViewById<View>(R.id.lyricFollow)
                // Some legacy landscape layouts do not contain this optional action.
                if (follow != null) assertFalse((follow.parent as View).isShown)
                a.findViewById<Button>(R.id.lyricsButton).performClick()
            }
            i.waitForIdleSync(); SystemClock.sleep(500)
            i.runOnMainSync {
                val art = a.findViewById<View>(R.id.albumArt)
                assertTrue("Cover stays visible as a thumbnail", art.isShown && art.scaleX < .5f)
                assertTrue(a.findViewById<View>(R.id.lyricsStage).isShown)
                assertTrue(a.findViewById<View>(R.id.musicVolume) is LiquidSeekBar)
                assertTrue(a.findViewById<Button>(R.id.lyricsButton).isSelected)
                a.findViewById<Button>(R.id.lyricsButton).performClick()
            }
            i.waitForIdleSync(); SystemClock.sleep(400)
            val screenshot = requireNotNull(i.uiAutomation.takeScreenshot())
            val dir = File(i.targetContext.cacheDir, "liquid-reference").apply { mkdirs() }
            File(dir, "player-controls.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            screenshot.recycle()
            i.runOnMainSync {
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.albumArt).visibility)
                a.findViewById<View>(R.id.closeButton).performClick()
            }
            SystemClock.sleep(550); assertTrue(a.isFinishing)
        } finally { i.runOnMainSync { a.finish() } }
    }
}
