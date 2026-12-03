package com.hapiptube.app.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo

object DownloadNotifications {
    const val CHANNEL_ID = "hapiptube_downloads"
    const val NOTIFICATION_ID_BASE = 1000

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "تنزيلات HapipTube",
            NotificationManager.IMPORTANCE_LOW // progress updates shouldn't make noise every tick
        )
        manager.createNotificationChannel(channel)
    }

    /** One notification slot per task, so parallel downloads (Phase 4) don't overwrite each other. */
    fun notificationId(taskId: Long): Int =
        NOTIFICATION_ID_BASE + (taskId % 100_000L).toInt().coerceAtLeast(0)

    fun progressNotification(
        context: Context,
        title: String,
        progressPercent: Int
    ): Notification =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText("جارٍ التنزيل... $progressPercent%")
            .setSmallIcon(android.R.drawable.stat_sys_download) // placeholder — real icon is a UI-phase task
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPercent, progressPercent <= 0)
            // Privacy (phase 6 audit): on the lock screen show a generic text, not the title of what is being downloaded.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setContentTitle("HapipTube")
                    .setContentText("تنزيل جارٍ")
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .build()
            )
            .build()

    /**
     * Android 14 (targetSdk 34+) crashes a foreground service that doesn't declare a type, and the
     * type passed here must match the one declared for WorkManager's SystemForegroundService in the
     * manifest (dataSync). The 3-arg ForegroundInfo constructor only exists/matters from API 29.
     */
    fun foregroundInfo(context: Context, taskId: Long, title: String, progressPercent: Int): ForegroundInfo {
        ensureChannel(context)
        val notification = progressNotification(context, title, progressPercent)
        val id = notificationId(taskId)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }
}
