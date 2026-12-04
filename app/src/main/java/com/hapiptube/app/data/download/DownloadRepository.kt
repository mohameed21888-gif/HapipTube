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
import com.hapiptube.app.data.extractor.DirectMedia
import com.hapiptube.app.data.extractor.MediaExtractorAdapter
import com.hapiptube.app.data.extractor.CompositeExtractorAdapter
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
 * Pause / Resume are real (D-016 item 16, replacing D-013's "no pause"): downloads are fetched in HTTP Range chunks into
 * `.part` files, so a paused task keeps its bytes and continues from them. Cancel drops the partial files.
 */
class DownloadRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val dao = AppDatabase.getInstance(appContext).downloadTaskDao()
    private val workManager = WorkManager.getInstance(appContext)
    private val extractor: MediaExtractorAdapter = CompositeExtractorAdapter.create(appContext)

    sealed interface EnqueueResult {
        data object Unsupported : EnqueueResult
        /** A site we recognise but have no extractor for (TikTok, Instagram...), so the message can name it. */
        data class KnownUnsupported(val displayName: String) : EnqueueResult
        data class Single(val taskId: Long) : EnqueueResult
        data class Batch(val count: Int, val truncated: Boolean) : EnqueueResult
    }

    /**
     * The qualities available for a single video link, for the quality picker (phase 2 UI). Each entry knows whether this
     * phone can play it ([QualityPlanner.Plan.fitsDevice]). Network errors propagate (IOException).
     */
    suspend fun listQualities(url: String): List<QualityPlanner.Plan> {
        val resolved = extractor.resolve(url.trim())
        return QualityPlanner.plan(resolved.videoStreams, resolved.audioStreams, android.os.Build.VERSION.SDK_INT, DeviceCapabilities::canPlay)
    }

    /** What a pasted link is, before the user picks a quality. Only the single-video case needs a network call. */
    sealed interface Prepared {
        data object Unsupported : Prepared
        data class KnownUnsupported(val displayName: String) : Prepared
        data object Playlist : Prepared
        data class Single(val plans: List<QualityPlanner.Plan>) : Prepared
    }

    /** Network errors propagate (IOException) so the caller can say "check your connection". */
    suspend fun prepare(rawUrl: String): Prepared {
        val url = normalizeUrl(rawUrl)
        SourceRegistry.forUrl(url)?.let { if (!it.supported) return Prepared.KnownUnsupported(it.displayName) }
        return when (extractor.classify(url)) {
            MediaExtractorAdapter.LinkKind.UNSUPPORTED -> Prepared.Unsupported
            MediaExtractorAdapter.LinkKind.PLAYLIST -> Prepared.Playlist
            MediaExtractorAdapter.LinkKind.SINGLE -> Prepared.Single(listQualities(url))
        }
    }

    suspend fun search(query: String) = extractor.search(query)

    suspend fun trending() = extractor.trending()

    fun observeAll(): Flow<List<DownloadTaskEntity>> = dao.observeAll()

    /**
     * Takes whatever the user pasted: a video becomes one task, a playlist becomes one task per video.
     * [mediaType] is "video", "audio" (MP3 via D-010) or "audio_m4a" (original M4A). [quality] is a label from [listQualities]; null = best the phone can play, up to 1080p.
     * Network errors while reading a playlist propagate (IOException) so the UI can say "check connection".
     */
    suspend fun enqueueFromUrl(rawUrl: String, mediaType: String, quality: String? = null): EnqueueResult {
        val url = normalizeUrl(rawUrl)
        SourceRegistry.forUrl(url)?.let { if (!it.supported) return EnqueueResult.KnownUnsupported(it.displayName) }
        return when (extractor.classify(url)) {
            MediaExtractorAdapter.LinkKind.UNSUPPORTED -> EnqueueResult.Unsupported
            MediaExtractorAdapter.LinkKind.SINGLE ->
                EnqueueResult.Single(createAndEnqueue(url, null, mediaType, batchId = null, quality = quality))
            MediaExtractorAdapter.LinkKind.PLAYLIST -> {
                val playlist = extractor.resolvePlaylist(url)
                val batchId = UUID.randomUUID().toString()
                playlist.items.forEach { createAndEnqueue(it.url, it.title.ifBlank { null }, mediaType, batchId, quality) }
                EnqueueResult.Batch(playlist.items.size, playlist.truncated)
            }
        }
    }

    /** Stops a queued/running/paused task and removes its partial files; progress is not kept. */
    suspend fun cancel(taskId: Long) {
        // Write the status first (atomic, only if still unfinished), then stop the worker: its next save() sees Cancelled.
        if (dao.cancelIfActive(taskId, System.currentTimeMillis()) == 0) return
        workManager.cancelUniqueWork(workName(taskId))
        // A paused task has no running worker to clean up after itself.
        DownloadWorker.deleteTaskFiles(appContext, taskId)
    }

    /** Pauses a waiting/running task. The bytes already downloaded stay on disk. */
    suspend fun pause(taskId: Long) {
        if (dao.pauseIfActive(taskId, System.currentTimeMillis()) == 0) return
        workManager.cancelUniqueWork(workName(taskId))
    }

    /** Continues a paused task from the bytes already on disk. */
    suspend fun resume(taskId: Long) {
        val task = dao.getById(taskId) ?: return
        if (task.status != "Paused") return
        dao.update(task.copy(status = "Queued", errorCode = null, updatedAt = System.currentTimeMillis()))
        enqueueWork(taskId, ExistingWorkPolicy.REPLACE)
    }

    /** Restarts a Failed/Cancelled task from zero (any leftover partial files were already removed). */
    suspend fun retry(taskId: Long) {
        val task = dao.getById(taskId) ?: return
        if (task.status != "Failed" && task.status != "Cancelled") return
        dao.update(
            task.copy(
                status = "Queued", errorCode = null, retryCount = 0,
                bytesDownloaded = 0, bytesTotal = null, quality = null, streamKey = null,
                updatedAt = System.currentTimeMillis()
            )
        )
        DownloadWorker.deleteTaskFiles(appContext, taskId)
        enqueueWork(taskId, ExistingWorkPolicy.REPLACE)
    }

    /**
     * Downloads one media file link found by the in-app browser. [headers] are what the page's own player sent
     * (Referer / User-Agent / Cookie for that host) so the server treats this like the page does.
     * Audio files keep their format; anything else is treated as a video file.
     */
    /** Registers a file the app produced itself (trim/compress/extract) as a finished item in the library. */
    suspend fun addLocalResult(title: String, destinationUri: String, mediaType: String, label: String?, sourceUrl: String): Long {
        val now = System.currentTimeMillis()
        return dao.insert(
            DownloadTaskEntity(
                sourceUrl = sourceUrl, title = title, mediaType = mediaType, requestedQuality = null, status = "Completed",
                destinationUri = destinationUri, bytesTotal = null, bytesDownloaded = 0, quality = label, createdAt = now, updatedAt = now
            )
        )
    }

    suspend fun enqueueDirect(pageUrl: String, mediaUrl: String, title: String?, headers: Map<String, String>): Long {
        val now = System.currentTimeMillis()
        val isAudio = DirectMedia.isAudioUrl(mediaUrl)
        val id = dao.insert(
            DownloadTaskEntity(
                sourceUrl = pageUrl, title = title, mediaType = if (isAudio) "audio_m4a" else "video", requestedQuality = null,
                status = "Queued", destinationUri = null, bytesTotal = null, bytesDownloaded = 0,
                directUrl = mediaUrl, directHeaders = DirectMedia.encodeHeaders(headers.mapValues { (k, v) -> if (k.equals("Referer", true)) v.substringBefore('?').substringBefore('#') else v }), createdAt = now, updatedAt = now
            )
        )
        enqueueWork(id, ExistingWorkPolicy.KEEP)
        return id
    }

    suspend fun clearFinished() = dao.clearFinished()

    /** A YouTube Shorts link is the same video as the normal watch link; use the form every extractor understands. */
    private fun normalizeUrl(raw: String): String =
        raw.trim().replace(SHORTS, "$1www.youtube.com/watch?v=$2")

    /** What "play without downloading" will use: a ready-made (picture + sound) file if the source offers one, and the best sound. */
    data class StreamTarget(
        val title: String,
        val thumbnailUrl: String?,
        val video: MediaExtractorAdapter.StreamOption?,
        val audio: MediaExtractorAdapter.StreamOption?
    )

    /** Reads the link and picks streams the platform's MediaPlayer can open directly (progressive MP4 / M4A). Null if none. */
    suspend fun streamTarget(rawUrl: String): StreamTarget? {
        val r = extractor.resolve(normalizeUrl(rawUrl))
        val video = r.videoStreams
            .filter { !it.videoOnly && it.mimeType.contains("mp4", ignoreCase = true) }
            .maxByOrNull { if (it.height in 1..720) it.height else 0 }
        val audio = QualityPlanner.bestAudio(r.audioStreams, preferM4a = true)
        if (video == null && audio == null) return null
        return StreamTarget(r.title, r.thumbnailUrl, video, audio)
    }

    /** T-008: after the app process was killed, make sure every unfinished task still has its WorkManager job (KEEP = no duplicates). */
    suspend fun recoverInterrupted() {
        dao.getActive()
            .filter { it.status in setOf("Queued", "Resolving", "Downloading", "Retrying") }
            .forEach { enqueueWork(it.id, ExistingWorkPolicy.KEEP) }
    }

    /** F-011: changes only the name shown in the app (the file on disk keeps its name). */
    suspend fun rename(taskId: Long, title: String) {
        val clean = title.trim().take(120)
        if (clean.isNotEmpty()) dao.updateTitle(taskId, clean, System.currentTimeMillis())
    }

    /** F-011: forgets a library item (the caller deletes the file first if the user asked for that). */
    suspend fun removeFromLibrary(taskId: Long) = dao.delete(taskId)

    private suspend fun createAndEnqueue(url: String, title: String?, mediaType: String, batchId: String?, quality: String? = null): Long {
        val now = System.currentTimeMillis()
        val id = dao.insert(
            DownloadTaskEntity(
                sourceUrl = url, title = title, mediaType = mediaType, requestedQuality = quality,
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
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (DownloadSettings.wifiOnly(appContext)) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build()
            )
            // Expedited so Android 12+ lets the foreground service start while the app is in the background.
            // If the system's expedited quota is used up, it still runs, as ordinary work.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(workName(taskId), policy, request)
    }

    private fun workName(taskId: Long) = "download-$taskId"

    companion object {
        private val SHORTS = Regex("^(https?://)(?:www\\.|m\\.)?youtube\\.com/shorts/([\\w-]{6,})", RegexOption.IGNORE_CASE)

        @Volatile private var INSTANCE: DownloadRepository? = null

        fun getInstance(context: Context): DownloadRepository =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: DownloadRepository(context).also { INSTANCE = it }
            }
    }
}
