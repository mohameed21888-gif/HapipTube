package com.hapiptube.app.data.download

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.hapiptube.app.data.extractor.AudioEncoderAdapter
import com.hapiptube.app.data.extractor.LameMp3EncoderAdapter
import com.hapiptube.app.data.extractor.MediaExtractorAdapter
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption
import com.hapiptube.app.data.extractor.CompositeExtractorAdapter
import com.hapiptube.app.data.extractor.DirectMedia
import com.hapiptube.app.data.local.AppDatabase
import com.hapiptube.app.data.local.DownloadTaskEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * One download task, start to finish (resumable).
 *
 * Media types: "video" (picture+sound file), "audio" (MP3, D-010), "audio_m4a" (the original M4A, no re-encoding).
 *
 * YouTube serves picture-only and audio-only streams separately, so a video task downloads BOTH into `.part` files
 * (HTTP Range chunks, see ChunkedHttpDownloader) and merges them with MediaMuxer (StreamMerger). Because every chunk
 * is already on disk, Pause / process death / network loss continue from the bytes we have instead of from zero.
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_TASK_ID = "task_id"
        private const val MAX_ATTEMPTS = 3
        private const val MAX_URL_REFRESHES = 3

        /** At most this many downloads run at once, process-wide (D-013). The rest stay "Queued". */
        const val MAX_PARALLEL_DOWNLOADS = 2
        private val slots = Semaphore(MAX_PARALLEL_DOWNLOADS)

        /** F-016: how long a queued worker waits for a free slot before giving the system its thread back and retrying. */
        private const val SLOT_WAIT_MS = 5 * 60 * 1000L

        /** F-026: one HTTP client (connection pool) for every download, instead of one per worker. */
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        /** One run per task at a time: a resumed task must not start writing while its previous run is still winding down. */
        private val taskLocks = ConcurrentHashMap<Long, Mutex>()

        fun workDir(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "downloads").apply { mkdirs() }

        /** Deletes every partial/temporary file of a task (used on cancel and on final failure). */
        fun deleteTaskFiles(context: Context, taskId: Long) {
            workDir(context).listFiles()?.forEach { if (it.name.startsWith("${taskId}_")) it.delete() }
        }
    }

    private class MergeFailedException(message: String, cause: Throwable?) : Exception(message, cause)
    private class NoSpaceException : Exception()

    /** What the task will actually download. Exactly one of [plan] / [audio] is set. */
    private class Selection(val plan: QualityPlanner.Plan?, val audio: StreamOption?) {
        val key: String get() = plan?.streamKey ?: "a${audio?.itag}"
        val label: String get() = plan?.label ?: ""
    }

    private val client get() = sharedClient
    private val downloader = ChunkedHttpDownloader(client)
    private val extractor: MediaExtractorAdapter = CompositeExtractorAdapter.create(applicationContext)

    override suspend fun getForegroundInfo(): ForegroundInfo =
        DownloadNotifications.foregroundInfo(
            applicationContext, inputData.getLong(KEY_TASK_ID, -1L), "HapipTube", 0
        )

    /**
     * The foreground notification is a nicety, never a requirement: when expedited quota is spent or the app is in the
     * background on API 31+, Android refuses to start the foreground service (IllegalStateException). The download must
     * then carry on as ordinary background work instead of being marked Failed.
     */
    private suspend fun showForeground(title: String, percent: Int) {
        try {
            setForeground(DownloadNotifications.foregroundInfo(applicationContext, inputData.getLong(KEY_TASK_ID, -1L), title, percent))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not allowed right now (or notification permission denied) - continue without it.
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val taskId = inputData.getLong(KEY_TASK_ID, -1L)
        if (taskId < 0) return@withContext Result.failure()
        val lock = taskLocks.getOrPut(taskId) { Mutex() }
        try {
            lock.withLock {
                val gotSlot = withTimeoutOrNull(SLOT_WAIT_MS) { slots.acquire(); true } ?: false
                if (!gotSlot) return@withLock Result.retry() // still queued: try again later (not a failure)
                try {
                    runTask(taskId)
                } finally {
                    slots.release()
                }
            }
        } finally {
            // F-026: do not keep one Mutex per task forever.
            if (!lock.isLocked) taskLocks.remove(taskId, lock)
        }
    }

    private suspend fun runTask(taskId: Long): Result {
        val dao = AppDatabase.getInstance(applicationContext).downloadTaskDao()
        // Loaded only now (after the lock): a pause/cancel/resume may have happened while this run was waiting.
        var current: DownloadTaskEntity = dao.getById(taskId) ?: return Result.failure()
        if (current.status in setOf("Paused", "Cancelled", "Completed")) return Result.success()

        suspend fun save(change: DownloadTaskEntity.() -> DownloadTaskEntity) {
            // Pause/Cancel are written from outside this worker. Never overwrite them with a late write from our stale copy.
            val status = dao.getById(taskId)?.status
            if (status == "Cancelled" || status == "Paused") throw CancellationException("stopped by user ($status)")
            current = current.change().copy(updatedAt = System.currentTimeMillis())
            dao.update(current)
        }

        /** Final failure: record it and drop the partial files (nothing will resume a Failed task from them). */
        suspend fun fail(code: String): Result {
            try {
                save { copy(status = "Failed", errorCode = code) }
            } catch (e: CancellationException) {
                // paused/cancelled in the same instant: that state wins
            }
            withContext(NonCancellable) { deleteTaskFiles(applicationContext, taskId) }
            return Result.failure()
        }

        val workDir = workDir(applicationContext)
        var finished = false
        try {
            showForeground(current.title ?: "HapipTube", 0)
            save { copy(status = "Resolving", errorCode = null) }

            var resolved = resolveSource(current)
            val isAudioTask = current.mediaType != "video"

            fun choose(r: MediaExtractorAdapter.ResolvedMedia): Selection? =
                if (isAudioTask) {
                    QualityPlanner.bestAudio(r.audioStreams, preferM4a = current.mediaType == "audio_m4a")?.let { Selection(null, it) }
                        // Sources that only offer a finished video file (TikTok, X...): MP3 can still be taken from its sound track.
                        ?: if (current.mediaType == "audio") {
                            r.videoStreams.filter { !it.videoOnly }.minByOrNull { if (it.height > 0) it.height else Int.MAX_VALUE }?.let { Selection(null, it) }
                        } else null
                } else {
                    val plans = QualityPlanner.plan(r.videoStreams, r.audioStreams, Build.VERSION.SDK_INT, DeviceCapabilities::canPlay)
                    (QualityPlanner.byKey(plans, current.streamKey)
                        ?: QualityPlanner.byLabel(plans, current.requestedQuality)
                        ?: QualityPlanner.defaultPlan(plans))?.let { Selection(it, null) }
                }

            var selection: Selection? = choose(resolved)
            if (selection == null) {
                return fail("NoMatchingStream")
            }
            // A different stream than the one the leftover bytes belong to (source changed) -> those bytes are useless.
            if (current.streamKey != null && current.streamKey != selection!!.key) deleteTaskFiles(applicationContext, taskId)

            val resolvedTitle = current.title ?: resolved.title.ifBlank { null }
            val first: Selection = selection!!
            val firstLabel = first.label.ifBlank { null }
            val firstKey = first.key
            save { copy(title = resolvedTitle, quality = firstLabel, streamKey = firstKey, thumbnailUrl = current.thumbnailUrl ?: resolved.thumbnailUrl) }

            // The files to fetch: (stream, part file). Order = audio first (small), then picture.
            fun targets(sel: Selection): List<Pair<StreamOption, File>> = buildList {
                sel.plan?.audio?.let { add(it to File(workDir, "${taskId}_a.part")) }
                sel.plan?.video?.let { add(it to File(workDir, "${taskId}_v.part")) }
                sel.audio?.let { add(it to File(workDir, "${taskId}_a.part")) }
            }

            save { copy(status = "Downloading") }

            // Probe every part's size first (so disk space is checked BEFORE downloading anything), then download.
            // A dead signed URL (403/404/410) re-resolves the source and carries on with the SAME streams from the
            // byte we already have.
            var refreshes = 0
            val totals = LongArray(targets(selection!!).size) { -1L }
            val rangeOk = BooleanArray(totals.size)
            var lastPercent = -1
            var lastNotifyAt = 0L
            var lastSaveAt = 0L
            val notifyTitle = resolvedTitle ?: "HapipTube"

            suspend fun probeAll() {
                val list = targets(selection!!)
                for (i in list.indices) {
                    val probe = downloader.probe(list[i].first.streamUrl, list[i].first.requestHeaders())
                    totals[i] = probe.totalBytes ?: 0L
                    rangeOk[i] = probe.rangeSupported
                }
                if (totals.all { it > 0 }) {
                    // Room for the parts AND the merged/encoded result (~2x), minus what is already on disk.
                    val needed = totals.sum() * 2 - list.sumOf { it.second.length() }
                    if (workDir.usableSpace < needed) throw NoSpaceException()
                }
            }

            suspend fun refresh() {
                if (++refreshes > MAX_URL_REFRESHES) {
                    throw MediaExtractorAdapter.ExtractionFailedException("رابط التنزيل انتهت صلاحيته ولم يتجدد")
                }
                resolved = resolveSource(current)
                val renewed = choose(resolved)
                if (renewed == null || renewed.key != selection!!.key) {
                    throw MediaExtractorAdapter.ExtractionFailedException("تغيّرت جودات المصدر أثناء التنزيل")
                }
                selection = renewed
            }

            while (true) { // probing may itself hit an expired URL
                try { probeAll(); break } catch (e: ChunkedHttpDownloader.StreamExpiredException) { refresh() }
            }

            var index = 0
            while (index < totals.size) {
                val list = targets(selection!!)
                val (stream, file) = list[index]
                try {
                    val knownTotal = if (totals.all { it > 0 }) totals.sum() else null
                    val before = list.take(index).sumOf { it.second.length() }
                    downloader.download(
                        url = stream.streamUrl, headers = stream.requestHeaders(), dest = file,
                        total = totals[index].takeIf { it > 0 }, rangeSupported = rangeOk[index]
                    ) { onDisk ->
                        val sum = before + onDisk
                        val percent = if (knownTotal != null) ((sum * 100) / knownTotal).toInt() else -1
                        // Saved at least every ~700 ms (not only per percent) so the screen can show a live speed.
                        val nowSave = SystemClock.elapsedRealtime()
                        if (percent != lastPercent || nowSave - lastSaveAt >= 700L) {
                            lastPercent = percent
                            lastSaveAt = nowSave
                            val now = nowSave
                            if (percent >= 0 && (now - lastNotifyAt >= 1000L || percent == 100)) {
                                lastNotifyAt = now
                                showForeground(notifyTitle, percent)
                            }
                            save { copy(bytesTotal = knownTotal, bytesDownloaded = sum) }
                        }
                    }
                    if (totals[index] > 0 && file.length() != totals[index]) throw IOException("حجم الجزء غير مطابق")
                    index++
                } catch (e: ChunkedHttpDownloader.StreamExpiredException) {
                    refresh()
                    while (true) {
                        try { probeAll(); break } catch (e2: ChunkedHttpDownloader.StreamExpiredException) { refresh() }
                    }
                }
            }

            save { copy(status = "Verifying") }
            val sel = selection!!
            val parts = targets(sel)
            if (parts.any { it.second.length() <= 0L }) throw IOException("الملف المُنزَّل فارغ")

            val safeTitle = sanitizeFileName((current.title ?: resolved.title).ifBlank { "media" })
            val finalFile: File
            val displayName: String
            val mime: String
            val isAudioOut = isAudioTask

            if (!isAudioTask) {
                val plan = sel.plan!!
                displayName = "$safeTitle (${plan.label}).${plan.extension}"
                mime = plan.mimeType
                finalFile = File(workDir, "${taskId}_out.${plan.extension}")
                val videoPart = parts.last().second // video is always the last target
                if (plan.audio == null) {
                    finalFile.delete()
                    check(videoPart.renameTo(finalFile)) { "تعذّر إعادة تسمية الملف النهائي" }
                } else {
                    val audioPart = parts.first().second
                    try {
                        StreamMerger.merge(videoPart, audioPart, finalFile, webm = plan.container == QualityPlanner.Container.WEBM)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        throw MergeFailedException(e.message ?: "فشل الدمج", e)
                    }
                    videoPart.delete(); audioPart.delete()
                }
            } else if (current.mediaType == "audio_m4a") {
                val a = sel.audio!!
                displayName = "$safeTitle (${a.fileExtension.uppercase()}).${a.fileExtension}"
                mime = mimeForAudioExtension(a.fileExtension)
                finalFile = File(workDir, "${taskId}_out.${a.fileExtension}")
                finalFile.delete()
                check(parts.first().second.renameTo(finalFile)) { "تعذّر إعادة تسمية الملف النهائي" }
            } else {
                // MP3: decode the audio-only container and re-encode with LAME (D-010, one encode at a time).
                val kbps = Mp3Quality.parse(current.requestedQuality)
                displayName = "$safeTitle (MP3 ${kbps}kbps).mp3"
                mime = "audio/mpeg"
                finalFile = File(workDir, "${taskId}_out.mp3")
                LameMp3EncoderAdapter(kbps).extractToMp3(parts.first().second, finalFile)
                parts.first().second.delete()
            }

            // Publish to the public library. If that fails the download itself still succeeded, so the file is
            // kept in the app folder and the task completes with that path instead of being thrown away/retried.
            val size = finalFile.length()
            val location = try {
                MediaStorePublisher.publish(applicationContext, finalFile, displayName, mime, isAudioOut)
                    .also { if (it != finalFile.absolutePath) finalFile.delete() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finalFile.absolutePath
            }

            // The browser's cookies/headers are only needed to download; do not keep them in the database afterwards.
            save { copy(status = "Completed", destinationUri = location, bytesDownloaded = size, bytesTotal = size, errorCode = null, directHeaders = null) }
            finished = true
            return Result.success()
        } catch (e: CancellationException) {
            // Paused (keep the parts), cancelled (drop them), or stopped by the system (keep: it will resume).
            withContext(NonCancellable) {
                if (dao.getById(taskId)?.status == "Cancelled") deleteTaskFiles(applicationContext, taskId)
            }
            throw e
        } catch (e: NoSpaceException) {
            return fail("NoSpace")
        } catch (e: MediaExtractorAdapter.ExtractionFailedException) {
            return fail("ExtractionFailed")
        } catch (e: AudioEncoderAdapter.EncodingFailedException) {
            return fail(if (e.cause is LinkageError) "Mp3Unavailable" else "EncodingFailed")
        } catch (e: MergeFailedException) {
            return fail("MergeFailed")
        } catch (e: IOException) {
            // Network drop / timeout / 5xx / 429: worth retrying. The parts are KEPT, so the retry continues, not restarts.
            return if (runAttemptCount + 1 < MAX_ATTEMPTS) {
                save { copy(status = "Retrying", retryCount = retryCount + 1, errorCode = "Network") }
                Result.retry()
            } else {
                fail("Network")
            }
        } catch (e: Exception) {
            return fail("Unknown")
        } finally {
            if (!finished) {
                // Temporary merged output of an interrupted run is never reusable.
                withContext(NonCancellable) { File(workDir, "${taskId}_out.mp4").delete(); File(workDir, "${taskId}_out.webm").delete(); File(workDir, "${taskId}_out.mp3").delete() }
            }
        }
    }

    /** The source is either a platform page (extractor / connector) or, for the browser's "download this file", a stored direct link. */
    private suspend fun resolveSource(task: DownloadTaskEntity): MediaExtractorAdapter.ResolvedMedia =
        DirectMedia.fromTask(task) ?: extractor.resolve(task.sourceUrl)

    private fun mimeForAudioExtension(ext: String): String = when (ext.lowercase()) {
        "m4a", "mp4" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "aac" -> "audio/aac"
        "ogg", "opus" -> "audio/ogg"
        "webm" -> "audio/webm"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        else -> "audio/mp4"
    }

    /** Removes characters illegal on common filesystems and caps the length (255-byte name limit). */
    /** Cuts to at most [max] characters WITHOUT splitting an emoji (a lone half of a surrogate pair breaks file names). */
    private fun truncateCodePoints(s: String, max: Int): String =
        if (s.codePointCount(0, s.length) <= max) s else s.substring(0, s.offsetByCodePoints(0, max))

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            // \p{Cf} = invisible format characters, incl. the right-to-left override used to fake file extensions.
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]"), "_")
            .trim()
            .trim('.')
            .let { truncateCodePoints(it, 80) }
            .trim()
        return cleaned.ifBlank { "media" }
    }
}
