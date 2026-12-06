package com.qingyin.a306player.automation

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Exercises the real ServiceSleepTimer, main Handler, listener alarm and disk preferences.
 * The pause callback is SYNTHETIC: no Activity, PlaybackService, controller or player is started.
 * Only sleep preferences are namespaced, so an existing playback service cannot consume a test
 * deadline or pause real music. Daily settings are read from the real app and never changed.
 * These are service-owner recreation tests, not a claim to kill/restart the OS process.
 */
@RunWith(AndroidJUnit4::class)
class AutomationDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun twoSecondDeadlineFiresOnceOnMainAndClearsPersistedDeadline() = preservingState {
        val callback = PauseProbe()
        open(callback)
        val deadline = setFor(2_000)

        assertExpires(callback, deadline)
        assertFalse("One deadline must not pause twice", callback.duplicate.await(1_200, MILLISECONDS))
        assertEquals(1, callback.calls.get())
    }

    @Test
    fun replacingDeadlineSuppressesTheOldCallbackAndUsesTheNewDeadline() = preservingState {
        val callback = PauseProbe()
        open(callback)
        val oldDeadline = setFor(2_000)
        val replacement = setFor(4_000)
        assertTrue("Replacement must be later than the original", replacement > oldDeadline)

        // Cross the original deadline while the replacement is still pending. Do not manually tick.
        assertFalse("The replaced deadline fired", callback.first.await(until(oldDeadline + 300), MILLISECONDS))
        assertEquals("A stale callback consumed the replacement", replacement, SleepTimer.deadlineMillis(context))
        assertExpires(callback, replacement)
    }

    @Test
    fun cancellingDeadlinePreventsPauseEvenAfterTheOldDeadlinePasses() = preservingState {
        val callback = PauseProbe()
        open(callback)
        val cancelledDeadline = setFor(2_000)
        onMain { assertTrue("Cancel must be durable", SleepTimer.cancel(context)) }
        assertNull(SleepTimer.deadlineMillis(context))

        assertFalse("Cancelled timer still paused", callback.first.await(until(cancelledDeadline + 500), MILLISECONDS))
        assertEquals(0, callback.calls.get())
        assertNull(SleepTimer.deadlineMillis(context))
    }

    @Test
    fun recreatingOwnerBeforeExpiryPreservesDeadlineInsteadOfRestartingDuration() = preservingState {
        val oldCallback = PauseProbe()
        val firstOwner = open(oldCallback)
        val deadline = setFor(4_000)
        onMain { firstOwner.close() }
        assertEquals("Closing the owner must retain the wall deadline", deadline, SleepTimer.deadlineMillis(context))

        assertFalse("Closed owner fired", oldCallback.first.await(until(deadline - 2_000), MILLISECONDS))
        val recovered = PauseProbe()
        open(recovered)
        assertEquals("Recreation changed the deadline", deadline, SleepTimer.deadlineMillis(context))
        // A fresh four-second countdown here would miss this original-deadline + 1s bound.
        assertExpires(recovered, deadline, graceMillis = 1_000)
        assertEquals("Disposed owner must remain silent", 0, oldCallback.calls.get())
    }

    @Test
    fun recreatingOwnerAfterExpiryImmediatelyConsumesThePersistedDeadlineOnce() = preservingState {
        val oldCallback = PauseProbe()
        val firstOwner = open(oldCallback)
        val deadline = setFor(2_000)
        onMain { firstOwner.close() }

        assertFalse("Closed owner fired", oldCallback.first.await(until(deadline + 300), MILLISECONDS))
        assertEquals("Deadline must survive while no owner exists", deadline, SleepTimer.deadlineMillis(context))
        val recovered = PauseProbe()
        open(recovered)
        // Expired recovery is synchronous in the constructor, not a restarted timer.
        assertEquals("Expired deadline was not consumed on recreation", 1, recovered.calls.get())
        assertTrue(recovered.onMain.get())
        assertTrue(recovered.firedAt.get() >= deadline)
        assertNull(SleepTimer.deadlineMillis(context))

        val anotherOwner = PauseProbe()
        open(anotherOwner)
        assertFalse("An already-consumed deadline fired again", anotherOwner.first.await(1_200, MILLISECONDS))
        assertEquals(0, oldCallback.calls.get())
        assertEquals(1, recovered.calls.get())
    }

    private inner class Fixture(val context: Context) {
        val owners = mutableListOf<ServiceSleepTimer>()

        fun open(probe: PauseProbe): ServiceSleepTimer = onMain {
            ServiceSleepTimer(context, probe::recordSyntheticPause).also { owners += it }
        }

        fun setFor(durationMillis: Long): Long {
            val deadline = onMain {
                assertTrue("Set must be durable", SleepTimer.set(context, durationMillis))
                requireNotNull(SleepTimer.deadlineMillis(context))
            }
            // Drain the preferences-listener message so replacement/cancel tests operate on an
            // actually armed timer, not just a value which the service has never observed.
            onMain { }
            return deadline
        }

        fun assertExpires(probe: PauseProbe, deadline: Long, graceMillis: Long = 5_000) {
            assertTrue("Real timer callback did not arrive by the deadline + grace",
                probe.first.await(until(deadline + graceMillis), MILLISECONDS))
            // pause() happens before the durable clear; wait for that same main-loop turn to finish.
            onMain { }
            assertEquals(1, probe.calls.get())
            assertTrue("Pause must run on the player's main looper", probe.onMain.get())
            assertTrue("Pause fired before the persisted wall-clock deadline", probe.firedAt.get() >= deadline)
            assertNull("Expired deadline was not cleared", SleepTimer.deadlineMillis(context))
        }
    }

    private class PauseProbe {
        val calls = AtomicInteger()
        val firedAt = AtomicLong()
        val onMain = AtomicBoolean()
        val first = CountDownLatch(1)
        val duplicate = CountDownLatch(1)

        fun recordSyntheticPause() {
            if (calls.incrementAndGet() == 1) {
                firedAt.set(System.currentTimeMillis())
                onMain.set(Looper.myLooper() == Looper.getMainLooper())
                first.countDown()
            } else duplicate.countDown()
        }
    }

    private fun preservingState(test: Fixture.() -> Unit) {
        val target = instrumentation.targetContext.applicationContext
        val context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences(if (name == SLEEP_PREFS) "$name-device-test" else name, mode)
        }
        val testPreferences = context.getSharedPreferences(SLEEP_PREFS, Context.MODE_PRIVATE)
        val userPreferences = target.getSharedPreferences(SLEEP_PREFS, Context.MODE_PRIVATE)
        val priorTestDeadline = testPreferences.getLong(DEADLINE, 0)
        val hadTestDeadline = testPreferences.contains(DEADLINE)
        val priorUserDeadline = userPreferences.getLong(DEADLINE, 0)
        val hadUserDeadline = userPreferences.contains(DEADLINE)
        val dailyBefore = DailyRecommendations.settings(target)
        val dailyPreferences = target.getSharedPreferences("musik-automation", Context.MODE_PRIVATE)
        val revisionBefore = dailyPreferences.getString("revision", null)
        val fixture = Fixture(context)
        try {
            onMain { assertTrue(SleepTimer.cancel(context)) }
            fixture.test()
        } finally {
            try {
                onMain {
                    try { fixture.owners.forEach { it.close() } }
                    finally {
                        // Restore the exact prior wall deadline, even if already expired. Calling
                        // set(duration) would move it, so cleanup alone uses the persisted schema.
                        val editor = testPreferences.edit()
                        if (hadTestDeadline) editor.putLong(DEADLINE, priorTestDeadline) else editor.remove(DEADLINE)
                        assertTrue("Failed to restore prior sleep deadline", editor.commit())
                    }
                }
            } finally {
                assertEquals(hadTestDeadline, testPreferences.contains(DEADLINE))
                assertEquals(priorTestDeadline, testPreferences.getLong(DEADLINE, 0))
                assertEquals("Real user timer presence changed", hadUserDeadline, userPreferences.contains(DEADLINE))
                assertEquals("Real user timer deadline changed", priorUserDeadline, userPreferences.getLong(DEADLINE, 0))
                // Do not assume the user started disabled; an existing enabled plan stays enabled.
                // No configure(), restore(), enqueue(), receiver, catalog or AI API is invoked.
                assertEquals("Sleep operations changed the daily plan", dailyBefore, DailyRecommendations.settings(target))
                assertEquals("Sleep operations revised the daily plan", revisionBefore, dailyPreferences.getString("revision", null))
            }
        }
    }

    private fun <T> onMain(action: () -> T): T {
        val task = FutureTask(Callable { action() })
        instrumentation.runOnMainSync(task)
        return try { task.get() } catch (failure: ExecutionException) { throw (failure.cause ?: failure) }
    }

    private fun until(wallTimeMillis: Long): Long = (wallTimeMillis - System.currentTimeMillis()).coerceAtLeast(0)

    companion object {
        private const val SLEEP_PREFS = "musik-sleep-timer"
        private const val DEADLINE = "deadlineWallClockMillis"
    }
}
