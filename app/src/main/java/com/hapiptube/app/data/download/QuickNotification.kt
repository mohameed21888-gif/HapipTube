package com.hapiptube.app.data.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.hapiptube.app.R
import com.hapiptube.app.ShareActivity

/**
 * Optional persistent notification (D-016 item 9): one tap on "الصق وحمّل" opens the share sheet, which reads the
 * copied link while it has focus (the only clipboard-safe way on Android 10+). Off by default. A plain ongoing
 * notification, no service: it survives until switched off, but a reboot clears it, so MainActivity re-posts it on launch.
 */
object QuickNotification {
    private const val CHANNEL = "hapiptube_quick"
    private const val ID = 7101
    private const val PREFS = "ui_settings"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("quick_notification", false)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("quick_notification", value).apply()
        sync(context)
    }

    /** Posts or removes the notification to match the setting. Never throws (missing notification permission is fine). */
    fun sync(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!isEnabled(context)) { nm.cancel(ID); return }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "اختصار اللصق والتنزيل", NotificationManager.IMPORTANCE_LOW))
            }
            val intent = Intent(context, ShareActivity::class.java).apply {
                action = ShareActivity.ACTION_PASTE_LINK
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pending = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("HapipTube")
                .setContentText("انسخ الرابط ثم اضغط هنا للتنزيل")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pending)
                .addAction(0, "الصق وحمّل", pending)
                .build()
            nm.notify(ID, n)
        } catch (e: Exception) {
            // Notifications blocked or unavailable: the tile and the in-app paste field still work.
        }
    }
}
