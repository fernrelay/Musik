package com.qingyin.a306player.automation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

internal object DailyNotifications {
    const val CHANNEL = "musik-daily-recommendations"
    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "每日推荐", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "仅在已启用每日推荐且生成成功时通知"
            })
    }

    fun allowed(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun show(context: Context, count: Int) {
        ensureChannel(context)
        if (!allowed(context)) return // Results remain available in the app after denial/revocation.
        val open = PendingIntent.getActivity(context, DailyRecommendations.JOB_ID,
            Intent(context, AutomationActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(DailyRecommendations.EXTRA_OPEN_AUTOMATION, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_today).setContentTitle("每日推荐已更新")
            .setContentText(if (count > 0) "已整理 $count 首歌曲，打开应用查看" else "选歌结果已保存，打开应用查看")
            .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
        try { context.getSystemService(NotificationManager::class.java).notify(DailyRecommendations.JOB_ID, notification) }
        catch (_: SecurityException) { /* Permission may have changed since allowed(). */ }
    }
}
