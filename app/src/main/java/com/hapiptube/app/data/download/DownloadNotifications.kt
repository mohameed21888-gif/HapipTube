package com.hapiptube.app.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ForegroundInfo
import com.hapiptube.app.MainActivity
import com.hapiptube.app.data.library.LibraryFiles
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.ui.components.formatBytes
import com.hapiptube.app.ui.components.formatEta
import com.hapiptube.app.ui.components.formatSpeed

/**
 * Download notifications (Batch 4):
 *  - running: progress bar, %, speed, size, time left, playlist position; actions Pause / Cancel; tap opens the downloads tab;
 *  - paused: Resume / Cancel;
 *  - finished / failed: a normal dismissible notification (tap opens the file, or the downloads tab when it cannot be opened).
 * Running notifications use the task's own id slot; paused / finished / failed use a second slot so that WorkManager removing
 * the running one when its worker stops can never erase them.
 */
object DownloadNotifications {
    const val CHANNEL_ID = "hapiptube_downloads"
    /** Finished / failed / paused: silent (a 20-video playlist must not beep 20 times) but visible in the shade. */
    const val RESULT_CHANNEL_ID = "hapiptube_download_results"
    const val NOTIFICATION_ID_BASE = 1000
    private const val STATE_ID_OFFSET = 200_000

    const val ACTION_OPEN_DOWNLOADS = "com.hapiptube.app.OPEN_DOWNLOADS"

    /** What a running notification shows. Everything but [title] and [percent] is optional. */
    data class Info(
        val title: String,
        val percent: Int,
        val doneBytes: Long = -1L,
        val totalBytes: Long? = null,
        val speedBps: Long? = null,
        val etaSeconds: Long? = null,
        /** "الفيديو 3 من 20" for playlist items. */
        val position: String? = null,
        /** Short phase text when there is no byte progress yet ("جارٍ التجهيز", "جارٍ الدمج"). */
        val phase: String? = null
    )

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "تنزيلات HapipTube", NotificationManager.IMPORTANCE_LOW) // progress ticks must be silent
            )
        }
        if (manager.getNotificationChannel(RESULT_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(RESULT_CHANNEL_ID, "اكتمال التنزيل وإيقافه", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    /** One notification slot per task, so parallel downloads don't overwrite each other. */
    fun notificationId(taskId: Long): Int =
        NOTIFICATION_ID_BASE + (taskId % 100_000L).toInt().coerceAtLeast(0)

    private fun stateId(taskId: Long): Int = notificationId(taskId) + STATE_ID_OFFSET

    // ---- pending intents -------------------------------------------------------------------------------------------

    private val immutable get() = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun openDownloadsIntent(context: Context, taskId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_DOWNLOADS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, requestCode(taskId, 0), intent, immutable)
    }

    private fun actionIntent(context: Context, taskId: Long, action: String, slot: Int): PendingIntent {
        val intent = Intent(context, DownloadActionReceiver::class.java)
            .setAction(action)
            .putExtra(DownloadActionReceiver.EXTRA_TASK_ID, taskId)
        return PendingIntent.getBroadcast(context, requestCode(taskId, slot), intent, immutable)
    }

    private fun requestCode(taskId: Long, slot: Int): Int = ((taskId % 100_000L).toInt() * 8) + slot

    // ---- running ---------------------------------------------------------------------------------------------------

    fun progressNotification(context: Context, taskId: Long, info: Info): Notification {
        val pct = info.percent.coerceIn(0, 100)
        val known = info.percent >= 0
        val parts = buildList {
            if (known) add("$pct%")
            info.speedBps?.takeIf { it > 0 }?.let { add(formatSpeed(it)) }
            info.etaSeconds?.let { add("باقي " + formatEta(it)) }
        }
        val line = parts.joinToString(" · ").ifBlank { info.phase ?: "جارٍ التنزيل…" }
        val sizeLine = when {
            info.doneBytes >= 0 && info.totalBytes != null -> "${formatBytes(info.doneBytes)} من ${formatBytes(info.totalBytes)}"
            info.doneBytes > 0 -> formatBytes(info.doneBytes)
            else -> null
        }
        val big = listOfNotNull(info.position, line, sizeLine).joinToString("\n")
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(info.title)
            .setContentText(line)
            .setSubText(info.position)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setSmallIcon(android.R.drawable.stat_sys_download) // placeholder - the real icon is a UI-phase task
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, pct, !known || (pct <= 0 && info.doneBytes <= 0))
            .setContentIntent(openDownloadsIntent(context, taskId))
            .addAction(0, "إيقاف مؤقت", actionIntent(context, taskId, DownloadActionReceiver.ACTION_PAUSE, 1))
            .addAction(0, "إلغاء", actionIntent(context, taskId, DownloadActionReceiver.ACTION_CANCEL, 2))
            // Privacy: on the lock screen show a generic text, not the title of what is being downloaded.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setContentTitle("HapipTube")
                    .setContentText("تنزيل جارٍ")
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .build()
            )
            .build()
    }

    /**
     * Android 14 (targetSdk 34+) crashes a foreground service that doesn't declare a type, and the
     * type passed here must match the one declared for WorkManager's SystemForegroundService in the
     * manifest (dataSync). The 3-arg ForegroundInfo constructor only exists/matters from API 29.
     */
    fun foregroundInfo(context: Context, taskId: Long, info: Info): ForegroundInfo {
        ensureChannel(context)
        val notification = progressNotification(context, taskId, info)
        val id = notificationId(taskId)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    // ---- paused / finished / failed --------------------------------------------------------------------------------

    private fun post(context: Context, id: Int, n: Notification) {
        try {
            val nm = NotificationManagerCompat.from(context)
            if (nm.areNotificationsEnabled()) nm.notify(id, n)
        } catch (e: SecurityException) {
            // Notification permission denied: the downloads tab still shows everything.
        } catch (e: Exception) {
            // A notification is never worth failing a download for.
        }
    }

    fun clearState(context: Context, taskId: Long) {
        try { NotificationManagerCompat.from(context).cancel(stateId(taskId)) } catch (ignored: Exception) {}
    }

    fun paused(context: Context, task: DownloadTaskEntity) {
        ensureChannel(context)
        val total = task.bytesTotal
        val pct = if (total != null && total > 0) (task.bytesDownloaded * 100 / total).toInt().coerceIn(0, 100) else null
        val text = "متوقف مؤقتًا" + (pct?.let { " · $it%" } ?: "")
        post(
            context, stateId(task.id),
            NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                .setContentTitle(task.title ?: "HapipTube")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_pause)
                .setOngoing(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setContentIntent(openDownloadsIntent(context, task.id))
                .addAction(0, "استئناف", actionIntent(context, task.id, DownloadActionReceiver.ACTION_RESUME, 3))
                .addAction(0, "إلغاء", actionIntent(context, task.id, DownloadActionReceiver.ACTION_CANCEL, 2))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
        )
    }

    fun completed(context: Context, taskId: Long, title: String, sizeBytes: Long, location: String, mediaType: String) {
        ensureChannel(context)
        // Tap opens the file itself when it is reachable; otherwise the downloads tab (which explains what happened).
        val tap = try {
            if (LibraryFiles.exists(context, location)) {
                PendingIntent.getActivity(context, requestCode(taskId, 4), LibraryFiles.viewIntent(context, location, mediaType), immutable)
            } else openDownloadsIntent(context, taskId)
        } catch (e: Exception) {
            openDownloadsIntent(context, taskId)
        }
        post(
            context, stateId(taskId),
            NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                .setContentTitle("اكتمل التنزيل")
                .setContentText(title + if (sizeBytes > 0) " · " + formatBytes(sizeBytes) else "")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(tap)
                .addAction(0, "التنزيلات", openDownloadsIntent(context, taskId))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                        .setContentTitle("HapipTube").setContentText("اكتمل تنزيل")
                        .setSmallIcon(android.R.drawable.stat_sys_download_done).build()
                )
                .build()
        )
    }

    fun failed(context: Context, taskId: Long, title: String) {
        ensureChannel(context)
        post(
            context, stateId(taskId),
            NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                .setContentTitle("تعذّر التنزيل")
                .setContentText("$title · افتح التنزيلات لمعرفة السبب")
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setContentIntent(openDownloadsIntent(context, taskId))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
        )
    }
}
