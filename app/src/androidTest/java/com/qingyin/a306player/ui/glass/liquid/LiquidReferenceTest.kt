package com.qingyin.a306player.ui.glass.liquid

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.geometry.Rect
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Device-rendered A/B checks against a no-lens control, not a duplicate shader implementation. */
class LiquidReferenceTest {
    private val i get() = InstrumentationRegistry.getInstrumentation()
    private fun launch() = i.startActivitySync(Intent(i.targetContext, LiquidReferenceActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LiquidReferenceActivity
    private fun settle() { i.waitForIdleSync(); SystemClock.sleep(350) }
    private fun capture(name: String): Bitmap {
        settle()
        return requireNotNull(i.uiAutomation.takeScreenshot()).also { bitmap ->
            val dir = File(i.targetContext.cacheDir, "liquid-reference").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun diff(a: Bitmap, b: Bitmap, r: Rect): Double {
        var delta = 0L; var count = 0
        for (y in r.top.toInt() until r.bottom.toInt() step 2) {
            for (x in r.left.toInt() until r.right.toInt() step 2) {
                val p = a.getPixel(x, y); val q = b.getPixel(x, y)
                delta += abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))
                count += 3
            }
        }
        return delta.toDouble() / count
    }
    @Test fun lensBendsBackgroundAndRespondsToNewBackgroundFrames() {
        val a = launch()
        try {
            i.runOnMainSync { a.motion = false; a.refract = false }
            val plain = capture("chart-no-lens")
            i.runOnMainSync { a.refract = true }
            val lens = capture("chart-lens")
            val r = a.glassBounds
            assertTrue("Measured real glass area", r.width > 300 && r.height > 100)
            // A capsule lens bends most at its two curved sides. The old sample
            // accidentally excluded them and measured the flat centre-top where
            // the normal has almost no lateral component. Keep the same A/B
            // threshold, but sample the actual optical rim on both sides.
            // The refracting band is 12dp deep regardless of the width of the
            // pill. Sampling a percentage alone includes unrefracted centre
            // pixels on wide phones and dilutes the optical measurement.
            val rimDepth = minOf(r.width * .08f, 12f * a.resources.displayMetrics.density)
            val leftRim = Rect(
                r.left + 2f,
                r.top + r.height * .36f,
                r.left + rimDepth,
                r.bottom - r.height * .36f,
            )
            val rightRim = Rect(
                r.right - rimDepth,
                r.top + r.height * .36f,
                r.right - 2f,
                r.bottom - r.height * .36f,
            )
            val rimDifference = (diff(plain, lens, leftRim) + diff(plain, lens, rightRim)) / 2.0
            assertTrue("Lens must change curved rim pixels, not merely the background tint: $rimDifference",
                rimDifference > 8)
            val outside = Rect(r.left, r.top - 40, r.right, r.top - 10)
            assertTrue("No full-screen filter", diff(plain, lens, outside) < 1)
            i.runOnMainSync { a.shift = 21f }
            val moved = capture("chart-background-moved")
            val movedDifference = (diff(lens, moved, leftRim) + diff(lens, moved, rightRim)) / 2.0
            assertTrue("Recorded background must update through glass", movedDifference > 8)
            i.runOnMainSync { a.light = true }
            capture("chart-light").recycle()
            plain.recycle(); lens.recycle(); moved.recycle()
        } finally { i.runOnMainSync { a.finish() } }
    }
    private fun pointer(action: Int, x: Float, y: Float, down: Long) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        i.sendPointerSync(e); e.recycle()
    }
    @Test fun pressHasFeedbackReturnsToRestAndClickWorksWithMotionOff() {
        val a = launch()
        try {
            val idle = capture("chart-rest")
            val r = a.glassBounds
            val t = SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN, r.center.x, r.center.y, t)
            val pressed = capture("chart-pressed")
            assertTrue("Pressed glass must visibly respond", diff(idle, pressed, r) > 2)
            pointer(MotionEvent.ACTION_CANCEL, r.center.x, r.center.y, t)
            SystemClock.sleep(1500)
            val released = capture("chart-released")
            assertTrue("No stuck highlight after cancellation", diff(idle, released, r) < 1.5)
            i.runOnMainSync { a.motion = false }
            settle()
            val tap = SystemClock.uptimeMillis()
            pointer(MotionEvent.ACTION_DOWN, r.center.x, r.center.y, tap)
            pointer(MotionEvent.ACTION_UP, r.center.x, r.center.y, tap)
            settle()
            assertEquals("Accessible click unaffected by motion opt-out", 1, a.clicks)
            idle.recycle(); pressed.recycle(); released.recycle()
        } finally { i.runOnMainSync { a.finish() } }
    }
}
