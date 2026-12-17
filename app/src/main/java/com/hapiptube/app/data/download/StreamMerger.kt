package com.hapiptube.app.data.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Merges a picture-only file and an audio-only file into one playable file with Android's own MediaMuxer
 * (no FFmpeg, no extra native code). Samples are copied, never re-encoded, so it is fast and lossless.
 *
 * MP4 output takes H.264 + AAC; WebM output takes VP9/VP8 + Opus/Vorbis (MediaMuxer WebM needs API 26+, which the
 * planner already enforces).
 */
object StreamMerger {

    suspend fun merge(videoFile: File, audioFile: File, output: File, webm: Boolean) {
        val vEx = MediaExtractor()
        val aEx = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            vEx.setDataSource(videoFile.absolutePath)
            aEx.setDataSource(audioFile.absolutePath)
            val vTrack = findTrack(vEx, "video/") ?: throw IOException("ملف الفيديو لا يحتوي مسار صورة")
            val aTrack = findTrack(aEx, "audio/") ?: throw IOException("ملف الصوت لا يحتوي مسار صوت")
            vEx.selectTrack(vTrack)
            aEx.selectTrack(aTrack)

            output.delete()
            muxer = MediaMuxer(
                output.absolutePath,
                if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            val vOut = muxer.addTrack(vEx.getTrackFormat(vTrack))
            val aOut = muxer.addTrack(aEx.getTrackFormat(aTrack))
            muxer.start()
            started = true

            val buffer = ByteBuffer.allocate(BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()
            var vDone = false
            var aDone = false
            var count = 0
            // Interleave by timestamp so players can stream/seek without jumping between two far-apart regions of the file.
            while (!vDone || !aDone) {
                if ((++count and 0x3FF) == 0) currentCoroutineContext().ensureActive()
                val takeVideo = when {
                    vDone -> false
                    aDone -> true
                    else -> vEx.sampleTime <= aEx.sampleTime
                }
                val ex = if (takeVideo) vEx else aEx
                buffer.clear()
                val size = ex.readSampleData(buffer, 0)
                if (size < 0) {
                    if (takeVideo) vDone = true else aDone = true
                    continue
                }
                info.set(0, size, ex.sampleTime.coerceAtLeast(0), flagsOf(ex))
                muxer.writeSampleData(if (takeVideo) vOut else aOut, buffer, info)
                ex.advance()
            }
        } catch (e: IOException) {
            output.delete(); throw e
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            output.delete(); throw e
        } catch (e: Exception) {
            output.delete()
            throw IOException("تعذّر دمج الصورة مع الصوت: ${e.message}", e)
        } finally {
            try { if (started) muxer?.stop() } catch (ignored: Exception) { output.delete() }
            try { muxer?.release() } catch (ignored: Exception) {}
            vEx.release()
            aEx.release()
        }
        if (!output.exists() || output.length() <= 0L) throw IOException("الملف المدموج فارغ")
    }

    private fun flagsOf(ex: MediaExtractor): Int =
        if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0

    private fun findTrack(ex: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }

    /** 8 MB: larger than any single 4K frame YouTube serves. */
    private const val BUFFER_BYTES = 8 * 1024 * 1024
}
