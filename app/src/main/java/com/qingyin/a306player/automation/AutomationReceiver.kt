package com.qingyin.a306player.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** No networking in a broadcast, and never starts a foreground playback service. */
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            DailyRecommendations.ACTION_DAILY -> {
                val store = AutomationStore(context)
                val revision = intent.getStringExtra(DailyRecommendations.EXTRA_REVISION)
                if (!store.schedule.enabled || revision != store.revision) return
                val due = intent.getLongExtra(DailyRecommendations.EXTRA_DUE, 0)
                // Arm tomorrow first so failed/offline/killed work cannot break the daily chain.
                DailyRecommendations.scheduleNext(context)
                if (due <= 0 || due > System.currentTimeMillis()) return
                DailyRecommendations.enqueue(context, store.revision, due)
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> DailyRecommendations.restore(context)
        }
    }
}
