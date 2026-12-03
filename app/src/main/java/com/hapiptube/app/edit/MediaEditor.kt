package com.hapiptube.app.edit

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What the user asked to do with a finished download (D-016 item 7). */
sealed interface EditRequest {
    /** Keep only [startMs]..[endMs]. */
    data class Trim(val startMs: Long, val endMs: Long) : EditRequest
    /** Re-encode a video smaller: [height] 720/480/360. */
    data class Compress(val height: Int) : EditRequest
    /** Keep only the sound, as an M4A (AAC) file. */
    data object ExtractAudio : EditRequest
}

class EditResult(val file: File, val mimeType: String, val isAudio: Boolean, val suffix: String, val extension: String)

/**
 * Media3 Transformer wrapper. Everything happens on this phone; nothing is uploaded. The result is written to the
 * app's cache first, and the caller publishes it (MediaStorePublisher) once it is complete, so a half-written file
 * can never appear in the user's gallery.
 */
@UnstableApi
object MediaEditor {

    /** Source length in milliseconds, or 0 when it cannot be read. */
    suspend fun durationMs(context: Context, uri: Uri): Long = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            try { r.release() } catch (e: Exception) { /* nothing to do */ }
        }
    }

    private fun bitrateFor(height: Int): Int = when {
        height >= 720 -> 2_500_000
        height >= 480 -> 1_200_000
        else -> 700_000
    }

    /**
     * Must be called from the main thread (Transformer requires the thread it is started on to have a Looper).
     * [onProgress] receives 0..100. Cancelling the coroutine cancels the export and deletes the partial file.
     */
    @Throws(IOException::class)
    suspend fun run(context: Context, source: Uri, request: EditRequest, onProgress: (Int) -> Unit): EditResult {
        val dir = File(context.cacheDir, "edits").apply { mkdirs() }
        val audioOnly = request is EditRequest.ExtractAudio
        val ext = if (audioOnly) "m4a" else "mp4"
        val out = File(dir, "edit_${System.currentTimeMillis()}.$ext")

        val itemBuilder = MediaItem.Builder().setUri(source)
        if (request is EditRequest.Trim) {
            itemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(request.startMs).setEndPositionMs(request.endMs).build()
            )
        }
        val edited = EditedMediaItem.Builder(itemBuilder.build()).apply {
            if (audioOnly) setRemoveVideo(true)
            if (request is EditRequest.Compress) setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(request.height))))
        }.build()

        val builder = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
        if (request is EditRequest.Compress) {
            builder.setEncoderFactory(
                DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrateFor(request.height)).build())
                    .build()
            )
        }

        var transformer: Transformer? = null
        val holder = ProgressHolder()
        try {
          coroutineScope {
            val poller = launch {
                while (true) {
                    delay(300)
                    val t = transformer
                    if (t != null && t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                }
            }
            try {
              suspendCancellableCoroutine<Unit> { cont ->
                val t = builder.addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (cont.isActive) cont.resumeWithException(IOException("تعذّر تنفيذ التعديل: ${exportException.errorCodeName}", exportException))
                    }
                }).build()
                transformer = t
                cont.invokeOnCancellation { try { t.cancel() } catch (e: Exception) { /* already finished */ } }
                t.start(edited, out.absolutePath)
              }
            } finally {
                poller.cancel()
            }
          }
            return EditResult(
                file = out,
                mimeType = if (audioOnly) "audio/mp4" else "video/mp4",
                isAudio = audioOnly,
                suffix = when (request) { is EditRequest.Trim -> "قص"; is EditRequest.Compress -> "${request.height}p مضغوط"; EditRequest.ExtractAudio -> "صوت" },
                extension = ext
            )
        } catch (e: Exception) {
            out.delete()
            throw e
        }
    }
}
