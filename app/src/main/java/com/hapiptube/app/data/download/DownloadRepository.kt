package com.hapiptube.app.data.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.hapiptube.app.data.extractor.MediaExtractorAdapter
import com.hapiptube.app.data.extractor.NewPipeExtractorAdapter
import com.hapiptube.app.data.local.AppDatabase
import com.hapiptube.app.data.local.DownloadTaskEntity
import com.hapiptube.app.data.sources.SourceRegistry
import kotlinx.coroutines.flow.Flow
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * The single entry point the UI uses to create and control downloads (Phase 4 "real Queue").
 *
 * Design: every task is a Room row (the source of truth the UI observes) + one WorkManager job named
 * "download-<id>". WorkManager gives persistence across process death and the network constraint;
 * DownloadWorker's semaphore limits how many actually run at once.
 *
 * Deliberately NOT offered: Pause/Resume. Resuming a partial file needs HTTP Range support, which
 * only some sources give (SKILL.md: "no general resume promise"), so a "pause" would really be
 * cancel + restart from zero. Cancel and Retry say exactly that.
 */
class DownloadRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dao = AppDatabase.getInstance(appContext).downloadTaskDao()
    private val workManager = WorkManager.getInstance(appContext)
    private val extractor: MediaExtractorAdapter = NewPipeExtractorAdapter()

    sealed interface EnqueueResult {
        data object Unsupported : EnqueueResult
        /** A site we recognise but have no extractor for (TikTok, Instagram...), so the message can name it. */
        data class KnownUnsupported(val displayName: String) : EnqueueResult
        data class Single(val taskId: Long) : EnqueueResult
        data class Batch(val count: Int, val truncated: Boolean) : EnqueueResult
    }

    fun observeAll(): Flow<List<DownloadTaskEntity>> = dao.observeAll()

    /**
     * Takes whatever the user pasted: a video becomes one task, a playlist becomes one task per video.
     * [mediaType] is "video" or "audio" (audio = MP3 via D-010).
     * Network errors while reading a playlist propagate (IOException) so the UI can say "check connection".
     */
    suspend fun enqueueFromUrl(rawUrl: String, mediaType: String): EnqueueResult {
        val url = rawUrl.trim()
        SourceRegistry.forUrl(url)?.let { if (!it.supported) return EnqueueResult.KnownUnsupported(it.displayName) }
        return when (extractor.classify(url)) {
            MediaExtractorAdapter.LinkKind.UNSUPPORTED -> EnqueueResult.Unsupported
            MediaExtractorAdapter.LinkKind.SINGLE ->
                EnqueueResult.Single(createAndEnqueue(url, null, mediaType, batchId = null))
            MediaExtractorAdapter.LinkKind.PLAYLIST -> {
                val playlist = extractor.resolvePlaylist(url)
                val batchId = UUID.randomUUID().toString()
                playlist.items.forEach { createAndEnqueue(it.url, it.title.ifBlank { null }, mediaType, batchId) }
                EnqueueResult.Batch(playlist.items.size, playlist.truncated)
            }
        }
    }

    /** Stops a queued/running task. Its partial file is removed by the worker; progress is not kept. */
    suspend fun cancel(taskId: Long) {
        // Write the status first (atomic, only if still unfinished), then stop the worker: its next save() sees Cancelled.
        if (dao.cancelIfActive(taskId, System.currentTimeMillis()) == 0) return
        workManager.cancelUniqueWork(workName(taskId))
    }

    /** Restarts a Failed/Cancelled task from zero. */
    suspend fun retry(taskId: Long) {
        val task = dao.getById(taskId) ?: return
        if (task.status != "Failed" && task.status != "Cancelled") return
        dao.update(
            task.copy(
                status = "Queued", errorCode = null, retryCount = 0,
                bytesDownloaded = 0, bytesTotal = null, updatedAt = System.currentTimeMillis()
            )
        )
        enqueueWork(taskId, ExistingWorkPolicy.REPLACE)
    }

    suspend fun clearFinished() = dao.clearFinished()

    private suspend fun createAndEnqueue(url: String, title: String?, mediaType: String, batchId: String?): Long {
        val now = System.currentTimeMillis()
        val id = dao.insert(
            DownloadTaskEntity(
                sourceUrl = url, title = title, mediaType = mediaType, requestedQuality = null,
                status = "Queued", destinationUri = null, bytesTotal = null, bytesDownloaded = 0,
                batchId = batchId, createdAt = now, updatedAt = now
            )
        )
        enqueueWork(id, ExistingWorkPolicy.KEEP)
        return id
    }

    private fun enqueueWork(taskId: Long, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_TASK_ID to taskId))
            // Without a network the job just waits (task stays "Queued") and starts itself when it returns.
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            // Expedited so Android 12+ lets the foreground service start while the app is in the background.
            // If the system's expedited quota is used up, it still runs, as ordinary work.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(workName(taskId), policy, request)
    }

    private fun workName(taskId: Long) = "download-$taskId"

    companion object {
        @Volatile private var INSTANCE: DownloadRepository? = null

        fun getInstance(context: Context): DownloadRepository =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: DownloadRepository(context).also { INSTANCE = it }
            }
    }
}
