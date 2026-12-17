package com.hapiptube.app.data.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Pause / Resume / Cancel buttons of the download notifications. Not exported: only our own PendingIntents reach it. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
        val action = intent.action
        if (taskId < 0 || action == null) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = DownloadRepository.getInstance(app)
                when (action) {
                    ACTION_PAUSE -> repo.pause(taskId)
                    ACTION_RESUME -> repo.resume(taskId)
                    ACTION_CANCEL -> repo.cancel(taskId)
                }
            } catch (e: Exception) {
                // Nothing to report from a notification button; the downloads tab shows the real state.
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_TASK_ID = "taskId"
        const val ACTION_PAUSE = "com.hapiptube.app.DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "com.hapiptube.app.DOWNLOAD_RESUME"
        const val ACTION_CANCEL = "com.hapiptube.app.DOWNLOAD_CANCEL"
    }
}
