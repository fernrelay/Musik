package com.qingyin.a306player.automation

import android.app.AlarmManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper

/** Main-process API. Does not start playback or create another player/service. */
object SleepTimer {
    private const val PREFS = "musik-sleep-timer"
    private const val DEADLINE = "deadlineWallClockMillis"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized fun deadlineMillis(context: Context): Long? = prefs(context).getLong(DEADLINE, 0).takeIf { it > 0 }

    /** Duration 1 second–24 hours. Durable before returning; replaces the previous timer. */
    @Synchronized fun set(context: Context, durationMillis: Long): Boolean {
        require(durationMillis in 1_000..86_400_000)
        return prefs(context).edit().putLong(DEADLINE, System.currentTimeMillis() + durationMillis).commit()
    }

    @Synchronized fun cancel(context: Context): Boolean = prefs(context).edit().remove(DEADLINE).commit()

    /** Re-read under the same lock as set/cancel: a stale callback cannot consume a replacement. */
    @Synchronized internal fun expire(context: Context, pause: () -> Unit) {
        val deadline = deadlineMillis(context) ?: return
        if (deadline > System.currentTimeMillis()) return
        pause()
        cancel(context)
    }

    internal fun preferences(context: Context): SharedPreferences = prefs(context)
}

/** Owned only by PlaybackService. All pause calls run on the sole player's main looper. */
class ServiceSleepTimer(context: Context, private val pause: () -> Unit) : AutoCloseable {
    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val prefs = SleepTimer.preferences(app)
    private var closed = false
    private var armedDeadline: Long? = null
    private val tick = Runnable { checkDeadline() }
    private val alarm = AlarmManager.OnAlarmListener { checkDeadline() }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        handler.post { checkDeadline() }
    }

    init {
        check(Looper.myLooper() == Looper.getMainLooper())
        prefs.registerOnSharedPreferenceChangeListener(listener)
        checkDeadline()
    }

    fun checkDeadline() {
        if (closed) return
        val deadline = SleepTimer.deadlineMillis(app)
        val remaining = AutomationTiming.sleepRemaining(deadline, System.currentTimeMillis())
        handler.removeCallbacks(tick)
        if (deadline != armedDeadline) {
            alarms.cancel(alarm)
            armedDeadline = deadline
            if (deadline != null && remaining != 0L) {
                // Listener alarms need no exact-alarm permission; they only live with this service.
                // ExoPlayer's existing LOCAL wake lock keeps its Handler running during playback.
                try { alarms.setExact(AlarmManager.RTC_WAKEUP, deadline, "musik-sleep", alarm, handler) }
                catch (_: SecurityException) { /* Handler remains the service timer. */ }
            }
        }
        when {
            remaining == null -> Unit
            remaining == 0L -> {
                SleepTimer.expire(app, pause) // Re-checks replacement/cancel races and process recovery.
                alarms.cancel(alarm)
                armedDeadline = null
                // If another thread replaced the deadline, its preferences listener re-arms it.
            }
            else -> handler.postDelayed(tick, minOf(remaining, 1_000L))
        }
    }

    override fun close() {
        closed = true
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        handler.removeCallbacksAndMessages(null)
        alarms.cancel(alarm)
        // Keep the wall deadline. Process/service destruction must not cancel the user's timer.
    }
}
