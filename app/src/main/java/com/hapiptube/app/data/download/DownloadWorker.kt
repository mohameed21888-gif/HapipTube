package com.hapiptube.app.data.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.hapiptube.app.data.extractor.AudioEncoderAdapter
import com.hapiptube.app.data.extractor.LameMp3EncoderAdapter
import com.hapiptube.app.data.extractor.MediaExtractorAdapter
import com.hapiptube.app.data.extractor.NewPipeExtractorAdapter
import com.hapiptube.app.data.local.AppDatabase
import com.hapiptube.app.data.local.DownloadTaskDao
import com.hapiptube.app.data.local.DownloadTaskEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Phase 3 scope: a single task, start to finish. Batch/queue coordination across many tasks at
 * once is Phase 4's job (WorkManager handles concurrency there; this worker only needs to behave
 * correctly for the one id it's given).
 */
class DownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_TASK_ID = "task_id"
        private const val MAX_ATTEMPTS = 3

        /**
         * At most this many downloads run at once, process-wide. Everything else waits as "Queued".
         * 2 = a real speed-up for batches without hammering the source (YouTube throttles/blocks
         * aggressive parallelism) or the battery. MP3 encoding is additionally serialised by the encoder itself.
         */
        const val MAX_PARALLEL_DOWNLOADS = 2
        private val slots = Semaphore(MAX_PARALLEL_DOWNLOADS)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val extractor: MediaExtractorAdapter = NewPipeExtractorAdapter()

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

        val dao = AppDatabase.getInstance(applicationContext).downloadTaskDao()
        var current: DownloadTaskEntity = dao.getById(taskId) ?: return@withContext Result.failure()

        // Every state change goes through here so `current` never goes stale (previously each update
        // copied the very first snapshot, silently discarding earlier changes such as retryCount).
        suspend fun save(change: DownloadTaskEntity.() -> DownloadTaskEntity) {
            // A user cancel writes "Cancelled" from outside this worker. Never overwrite it with a late progress/failure
            // write from our stale copy (the UI would show a cancelled task as running or failed).
            if (dao.getById(taskId)?.status == "Cancelled") throw CancellationException("cancelled by user")
            current = current.change().copy(updatedAt = System.currentTimeMillis())
            dao.update(current)
        }

        // Wait for a slot BEFORE touching the network or showing a foreground notification.
        // Cancelling while waiting throws here, before `try`, so a permit is only released if it was taken.
        slots.acquire()
        var rawFile: File? = null
        var finished = false
        try {
            showForeground(current.title ?: "HapipTube", 0)

            save { copy(status = "Resolving", errorCode = null) }
            val resolved = extractor.resolve(current.sourceUrl)

            val chosen = if (current.mediaType == "audio") {
                resolved.audioStreams.maxByOrNull { it.bitrateKbps ?: 0 }
            } else {
                resolved.videoStreams.firstOrNull { it.label == current.requestedQuality }
                    // No (or unavailable) preference: take the highest resolution ("720p" -> 720), not an arbitrary first entry.
                    ?: resolved.videoStreams.maxByOrNull { it.label.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            }
            if (chosen == null) {
                save { copy(status = "Failed", errorCode = "NoMatchingStream") }
                return@withContext Result.failure()
            }

            val outputDir = File(applicationContext.getExternalFilesDir(null), "downloads").apply { mkdirs() }
            // Task id in the name: two videos with the same title must not overwrite each other.
            val baseName = "${sanitizeFileName(resolved.title.ifBlank { "media" })}_$taskId"
            val tmp = File(outputDir, "$baseName.tmp")
            rawFile = tmp

            save { copy(status = "Downloading", title = title ?: resolved.title.ifBlank { null }) }
            val downloadedBytes = downloadToFile(chosen.streamUrl, tmp, taskId, current.title ?: "HapipTube") { total, read ->
                save { copy(bytesTotal = total, bytesDownloaded = read) }
            }

            save { copy(status = "Verifying", bytesDownloaded = downloadedBytes) }
            if (tmp.length() <= 0L) throw IOException("الملف المُنزَّل فاضي")

            val finalFile: File
            if (current.mediaType == "audio") {
                // The chosen stream is already an audio-only container (m4a / webm-opus); it is decoded
                // and re-encoded to MP3 per the user's explicit request (D-010: LAME, not FFmpegKit).
                finalFile = File(outputDir, "$baseName.mp3")
                LameMp3EncoderAdapter().extractToMp3(tmp, finalFile)
                tmp.delete()
            } else {
                finalFile = File(outputDir, "$baseName.${chosen.fileExtension}")
                if (finalFile.exists()) finalFile.delete()
                check(tmp.renameTo(finalFile)) { "تعذّر إعادة تسمية الملف النهائي" }
            }

            // Publish to the public library. If that fails the download itself still succeeded, so the file is
            // kept in the app folder and the task completes with that path instead of being thrown away/retried.
            val isAudio = current.mediaType == "audio"
            val size = finalFile.length()
            val location = try {
                MediaStorePublisher.publish(
                    applicationContext, finalFile, finalFile.name,
                    mimeType = if (isAudio) "audio/mpeg" else chosen.mimeType.ifBlank { "video/mp4" },
                    isAudio = isAudio
                ).also { if (it != finalFile.absolutePath) finalFile.delete() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finalFile.absolutePath
            }

            save { copy(status = "Completed", destinationUri = location, bytesDownloaded = size) }
            finished = true
            Result.success()
        } catch (e: CancellationException) {
            // WorkManager stopped us (user cancel, constraint lost, system). Must propagate untouched;
            // swallowing it would mark a merely-interrupted task as Failed. Who sets Paused/Cancelled
            // is Phase 4's queue logic, not decided here.
            throw e
        } catch (e: MediaExtractorAdapter.ExtractionFailedException) {
            save { copy(status = "Failed", errorCode = "ExtractionFailed") }
            Result.failure()
        } catch (e: AudioEncoderAdapter.EncodingFailedException) {
            save { copy(status = "Failed", errorCode = "EncodingFailed") }
            Result.failure()
        } catch (e: IOException) {
            // Network drop / timeout / incomplete body / 5xx / 429: worth retrying with WorkManager backoff.
            if (runAttemptCount + 1 < MAX_ATTEMPTS) {
                save { copy(status = "Retrying", retryCount = retryCount + 1, errorCode = "Network") }
                Result.retry()
            } else {
                save { copy(status = "Failed", errorCode = "Network") }
                Result.failure()
            }
        } catch (e: Exception) {
            save { copy(status = "Failed", errorCode = "Unknown") }
            Result.failure()
        } finally {
            // A half-written .tmp is useless (no resume support yet) — never leave it behind.
            if (!finished) rawFile?.delete()
            slots.release()
        }
    }

    /** Streams [url] into [destination]; returns the number of bytes written. */
    private suspend fun downloadToFile(
        url: String,
        destination: File,
        taskId: Long,
        notificationTitle: String,
        onProgress: suspend (totalBytes: Long?, readBytes: Long) -> Unit
    ): Long {
        val request = Request.Builder().url(url).build()
        val call = client.newCall(request)
        // A blocking socket read ignores coroutine cancellation until its 30 s timeout; cancelling the call makes
        // "Cancel" take effect immediately. (No-op on normal completion: the handler only acts when cancelled.)
        currentCoroutineContext()[Job]?.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
        call.execute().use { response ->
            if (!response.isSuccessful) {
                // 429 and 5xx are transient -> IOException (retried). Anything else (403/404/410: the
                // stream URL expired or is not allowed) won't improve by waiting -> extraction-level failure.
                if (response.code == 429 || response.code in 500..599) {
                    throw IOException("خطأ مؤقت من المصدر — كود ${response.code}")
                }
                throw MediaExtractorAdapter.ExtractionFailedException("فشل تنزيل الملف — كود ${response.code}")
            }
            val body = response.body ?: throw MediaExtractorAdapter.ExtractionFailedException("استجابة فاضية من المصدر")
            val totalBytes = body.contentLength().takeIf { it > 0 }
            var bytesRead = 0L
            var lastReportedPercent = -1
            var lastNotifyAt = 0L

            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        bytesRead += read

                        if (totalBytes != null) {
                            val percent = ((bytesRead * 100) / totalBytes).toInt()
                            if (percent != lastReportedPercent) {
                                lastReportedPercent = percent
                                // At most one notification refresh per second (100 updates on a fast link is just churn).
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (now - lastNotifyAt >= 1000L || percent == 100) {
                                    lastNotifyAt = now
                                    showForeground(notificationTitle, percent)
                                }
                                onProgress(totalBytes, bytesRead)
                            }
                        }
                    }
                }
            }

            // A connection cut mid-body can end the stream cleanly from the reader's side; comparing
            // against Content-Length is what actually catches a truncated file.
            if (totalBytes != null && bytesRead != totalBytes) {
                throw IOException("التنزيل انقطع قبل الاكتمال ($bytesRead من $totalBytes)")
            }
            return bytesRead
        }
    }

    /** Removes characters illegal on common filesystems and caps the length (255-byte name limit). */
    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
            .take(80)
            .trim()
        return cleaned.ifBlank { "media" }
    }
}
