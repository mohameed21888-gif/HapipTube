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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
        /** The same link was already downloaded ([finished]) or is being downloaded now. Nothing was added. */
        data class Duplicate(val taskId: Long, val finished: Boolean) : EnqueueResult
        data class Batch(val count: Int, val truncated: Boolean) : EnqueueResult
    }

    /** Everything the quality sheet needs about one video: quality plans, audio language tracks (only when there are several), and length. */
    data class VideoOptions(val plans: List<QualityPlanner.Plan>, val audioTracks: List<AudioTrackChoice>, val durationSeconds: Long?, val plansByTrack: Map<String, List<QualityPlanner.Plan>> = emptyMap())
    data class AudioTrackChoice(val id: String, val label: String, val original: Boolean)

    suspend fun listOptions(url: String): VideoOptions {
        val resolved = extractor.resolve(url.trim())
        val plans = QualityPlanner.plan(resolved.videoStreams, resolved.audioStreams, android.os.Build.VERSION.SDK_INT, DeviceCapabilities::canPlay)
        val tracks = resolved.audioStreams
            .filter { it.audioTrackId != null }
            .groupBy { it.audioTrackId!! }
            .map { (id, streams) ->
                val s = streams.first()
                val kind = when (s.audioTrack) {
                    "ORIGINAL" -> "الأصلي"
                    "DUBBED" -> "مدبلج"
                    "DESCRIPTIVE" -> "وصف صوتي"
                    "SECONDARY" -> "إضافي"
                    else -> null
                }
                val name = s.audioLanguage ?: "لغة غير معروفة"
                AudioTrackChoice(id, if (kind != null) "$name · $kind" else name, s.audioTrack == "ORIGINAL")
            }
            .sortedByDescending { it.original }
        val multi = tracks.size > 1
        // Plans (qualities + sizes) depend on the chosen language, so they are computed per track and the sheet shows the right ones.
        val byTrack = if (multi) tracks.associate { t ->
            t.id to QualityPlanner.plan(resolved.videoStreams, resolved.audioStreams, android.os.Build.VERSION.SDK_INT, DeviceCapabilities::canPlay, t.id)
        } else emptyMap()
        return VideoOptions(plans, if (multi) tracks else emptyList(), resolved.durationSeconds, byTrack)
    }

    /** What a pasted link is, before the user picks a quality. Only the single-video case needs a network call. */
    sealed interface Prepared {
        data object Unsupported : Prepared
        data class KnownUnsupported(val displayName: String) : Prepared
        data object Playlist : Prepared
        data class Single(val plans: List<QualityPlanner.Plan>, val audioTracks: List<AudioTrackChoice> = emptyList(), val durationSeconds: Long? = null, val plansByTrack: Map<String, List<QualityPlanner.Plan>> = emptyMap()) : Prepared
    }

    /** Network errors propagate (IOException) so the caller can say "check your connection". */
    suspend fun prepare(rawUrl: String): Prepared {
        val url = normalizeUrl(rawUrl)
        SourceRegistry.forUrl(url)?.let { if (!it.supported) return Prepared.KnownUnsupported(it.displayName) }
        return when (extractor.classify(url)) {
            MediaExtractorAdapter.LinkKind.UNSUPPORTED -> Prepared.Unsupported
            MediaExtractorAdapter.LinkKind.PLAYLIST -> Prepared.Playlist
            MediaExtractorAdapter.LinkKind.SINGLE ->
                try {
                    listOptions(url).let { Prepared.Single(it.plans, it.audioTracks, it.durationSeconds, it.plansByTrack) }
                } catch (e: MediaExtractorAdapter.PlaylistLinkException) {
                    knownPlaylists += url
                    Prepared.Playlist // universal engine: a channel / profile / list link, found out only when it was read
                }
        }
    }

    suspend fun search(query: String) = extractor.search(query)

    /**
     * "الرائج في مصر": one search per picked category (or one general search), run side by side and mixed. A category that
     * fails is skipped; only when EVERY one fails does the caller see the error.
     */
    suspend fun trendingFor(ids: Set<String>): List<com.hapiptube.app.data.extractor.MediaExtractorAdapter.VideoCard> =
        kotlinx.coroutines.coroutineScope {
            val jobs = TrendingCategories.toFetch(ids).map { c ->
                async {
                    try { Result.success(extractor.search(c.query).take(10)) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { Result.failure(e) }
                }
            }
            val results = jobs.awaitAll()
            if (results.all { it.isFailure }) throw results.first().exceptionOrNull() ?: java.io.IOException("trending failed")
            TrendingCategories.interleave(results.map { it.getOrNull().orEmpty() }) { it.url }
        }

    fun observeAll(): Flow<List<DownloadTaskEntity>> = dao.observeAll()

    /**
     * Takes whatever the user pasted: a video becomes one task, a playlist becomes one task per video.
     * [mediaType] is "video", "audio" (MP3 via D-010) or "audio_m4a" (original M4A). [quality] is a label from [listOptions] plans; null = best the phone can play, up to 1080p.
     * Network errors while reading a playlist propagate (IOException) so the UI can say "check connection".
     */
    suspend fun enqueueFromUrl(rawUrl: String, mediaType: String, quality: String? = null, allowDuplicate: Boolean = false, outputFormat: String? = null, audioTrackId: String? = null): EnqueueResult {
        val url = normalizeUrl(rawUrl)
        SourceRegistry.forUrl(url)?.let { if (!it.supported) return EnqueueResult.KnownUnsupported(it.displayName) }
        return when (extractor.classify(url)) {
            MediaExtractorAdapter.LinkKind.UNSUPPORTED -> EnqueueResult.Unsupported
            MediaExtractorAdapter.LinkKind.SINGLE -> {
                val existing = if (allowDuplicate) null else dao.findExisting(url, mediaType)?.takeIf { t ->
                    // A finished download whose file the user already deleted is not a duplicate.
                    t.status != "Completed" || t.destinationUri == null ||
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hapiptube.app.data.library.LibraryFiles.exists(appContext, t.destinationUri) }
                }
                if (existing != null) return EnqueueResult.Duplicate(existing.id, existing.status == "Completed")
                // prepare() learned that this link is a list/channel/profile (only the universal engine can tell).
                if (url in knownPlaylists) return enqueuePlaylist(url, mediaType, quality, outputFormat)
                EnqueueResult.Single(createAndEnqueue(url, null, mediaType, batchId = null, quality = quality, outputFormat = outputFormat, audioTrackId = audioTrackId))
            }
            MediaExtractorAdapter.LinkKind.PLAYLIST -> enqueuePlaylist(url, mediaType, quality, outputFormat)
        }
    }

    /**
     * A playlist/channel becomes one task per video, in a folder named after the list, numbered oldest = 1, and
     * downloaded ONE AT A TIME in that order (only the first is started here; [advanceBatch] starts each next one).
     */
    /** True when this link is read and downloaded by the universal engine (so its extra formats, like MKV and FLAC, are available). */
    fun usesUniversalEngine(rawUrl: String): Boolean = (extractor as? CompositeExtractorAdapter)?.usesUniversalEngine(normalizeUrl(rawUrl)) ?: false

    private suspend fun enqueuePlaylist(url: String, mediaType: String, quality: String?, outputFormat: String?): EnqueueResult {
        val playlist = extractor.resolvePlaylist(url, PLAYLIST_CAP)
        val items = if (playlist.newestFirst) playlist.items.reversed() else playlist.items
        val batchId = UUID.randomUUID().toString()
        val folder = FileNames.sanitize(playlist.title, 60)
        items.forEachIndexed { i, item ->
            createAndEnqueue(
                item.url, item.title.ifBlank { null }, mediaType, batchId, quality,
                enqueue = false, playlistName = folder, playlistIndex = i + 1, playlistTotal = items.size, outputFormat = outputFormat
            )
        }
        advanceBatch(batchId)
        return EnqueueResult.Batch(items.size, playlist.truncated)
    }

    /**
     * Starts the next waiting item of a playlist, but only when none of its items is being worked on. Called after a
     * playlist is queued, whenever an item finishes/fails/is cancelled, and after the app restarts.
     */
    suspend fun advanceBatch(batchId: String) {
        if (dao.countRunningInBatch(batchId) > 0) return
        val next = dao.nextQueuedInBatch(batchId) ?: return
        enqueueWork(next.id, ExistingWorkPolicy.KEEP)
    }

    /** Links that [prepare] found to be lists/channels/profiles (the universal engine only learns this by reading the link). */
    private val knownPlaylists: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Stops a queued/running/paused task and removes its partial files; progress is not kept. */
    suspend fun cancel(taskId: Long) {
        // Write the status first (atomic, only if still unfinished), then stop the worker: its next save() sees Cancelled.
        if (dao.cancelIfActive(taskId, System.currentTimeMillis()) == 0) return
        workManager.cancelUniqueWork(workName(taskId))
        DownloadNotifications.clearState(appContext, taskId)
        try { androidx.core.app.NotificationManagerCompat.from(appContext).cancel(DownloadNotifications.notificationId(taskId)) } catch (ignored: Exception) {}
        // A paused task has no running worker to clean up after itself.
        DownloadWorker.deleteTaskFiles(appContext, taskId)
        // Cancelling one item of a playlist lets the next one start.
        dao.getById(taskId)?.batchId?.let { advanceBatch(it) }
    }

    /** Pauses a waiting/running task. The bytes already downloaded stay on disk. */
    suspend fun pause(taskId: Long) {
        if (dao.pauseIfActive(taskId, System.currentTimeMillis()) == 0) return
        workManager.cancelUniqueWork(workName(taskId))
        dao.getById(taskId)?.let { DownloadNotifications.paused(appContext, it) }
    }

    /** Continues a paused task from the bytes already on disk. */
    suspend fun resume(taskId: Long) {
        val task = dao.getById(taskId) ?: return
        if (task.status != "Paused") return
        DownloadNotifications.clearState(appContext, taskId)
        dao.update(task.copy(status = "Queued", errorCode = null, updatedAt = System.currentTimeMillis()))
        enqueueWork(taskId, ExistingWorkPolicy.REPLACE)
    }

    /** Restarts a Failed/Cancelled task from zero (any leftover partial files were already removed). */
    suspend fun retry(taskId: Long) {
        val task = dao.getById(taskId) ?: return
        if (task.status != "Failed" && task.status != "Cancelled") return
        DownloadNotifications.clearState(appContext, taskId)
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

    /**
     * Downloads one media file link found by the in-app browser. There is nothing to extract: the link and the headers the
     * page's player used (Referer, User-Agent, same-site cookies) are stored on the task and the worker downloads them as is.
     */
    suspend fun enqueueDirect(pageUrl: String, mediaUrl: String, title: String?, headers: Map<String, String>): Long {
        val now = System.currentTimeMillis()
        val id = dao.insert(
            DownloadTaskEntity(
                sourceUrl = pageUrl, title = title, mediaType = if (DirectMedia.isAudioUrl(mediaUrl)) "audio_m4a" else "video",
                requestedQuality = null, status = "Queued", destinationUri = null, bytesTotal = null, bytesDownloaded = 0,
                directUrl = mediaUrl, directHeaders = DirectMedia.encodeHeaders(headers), createdAt = now, updatedAt = now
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
            .filter { !it.videoOnly && it.streamUrl.isNotBlank() && it.mimeType.contains("mp4", ignoreCase = true) }
            .maxByOrNull { if (it.height in 1..720) it.height else 0 }
        val audio = QualityPlanner.bestAudio(r.audioStreams.filter { it.streamUrl.isNotBlank() }, preferM4a = true)
        if (video == null && audio == null) return null
        return StreamTarget(r.title, r.thumbnailUrl, video, audio)
    }

    /** T-008: after the app process was killed, make sure every unfinished task still has its WorkManager job (KEEP = no duplicates). */
    suspend fun recoverInterrupted() {
        val unfinished = dao.getActive()
        val active = unfinished.filter { it.status in setOf("Queued", "Resolving", "Downloading", "Verifying", "Retrying") }
        active.filter { it.batchId == null }.forEach { enqueueWork(it.id, ExistingWorkPolicy.KEEP) }
        // Playlist items go one at a time: restart only the earliest unfinished item of each playlist,
        // and none at all while the user has one of its items paused.
        val pausedBatches = unfinished.filter { it.status == "Paused" }.mapNotNull { it.batchId }.toSet()
        active.filter { it.batchId != null && it.batchId !in pausedBatches }.groupBy { it.batchId }.values.forEach { items ->
            items.minByOrNull { it.playlistIndex ?: Int.MAX_VALUE }?.let { enqueueWork(it.id, ExistingWorkPolicy.KEEP) }
        }
    }

    /** F-011: changes only the name shown in the app (the file on disk keeps its name). */
    suspend fun rename(taskId: Long, title: String) {
        val clean = title.trim().take(120)
        if (clean.isNotEmpty()) dao.updateTitle(taskId, clean, System.currentTimeMillis())
    }

    /** F-011: forgets a library item (the caller deletes the file first if the user asked for that). */
    suspend fun removeFromLibrary(taskId: Long) {
        DownloadNotifications.clearState(appContext, taskId)
        dao.delete(taskId)
    }

    private suspend fun createAndEnqueue(
        url: String, title: String?, mediaType: String, batchId: String?, quality: String? = null,
        enqueue: Boolean = true, playlistName: String? = null, playlistIndex: Int? = null, playlistTotal: Int? = null, outputFormat: String? = null, audioTrackId: String? = null
    ): Long {
        val now = System.currentTimeMillis()
        val id = dao.insert(
            DownloadTaskEntity(
                sourceUrl = url, title = title, mediaType = mediaType, requestedQuality = quality,
                status = "Queued", destinationUri = null, bytesTotal = null, bytesDownloaded = 0,
                batchId = batchId, createdAt = now, updatedAt = now,
                playlistName = playlistName, playlistIndex = playlistIndex, playlistTotal = playlistTotal, outputFormat = outputFormat, audioTrackId = audioTrackId
            )
        )
        if (enqueue) enqueueWork(id, ExistingWorkPolicy.KEEP)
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

        /** The most items one playlist/channel link may add (keeps the queue and storage sane; the UI says when it was cut). */
        private const val PLAYLIST_CAP = 1000

        @Volatile private var INSTANCE: DownloadRepository? = null

        fun getInstance(context: Context): DownloadRepository =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: DownloadRepository(context).also { INSTANCE = it }
            }
    }
}
