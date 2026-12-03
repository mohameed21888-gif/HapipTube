package com.hapiptube.app.data.extractor

import com.hapiptube.app.data.extractor.MediaExtractorAdapter.ResolvedMedia
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption
import com.hapiptube.app.data.local.DownloadTaskEntity
import org.json.JSONObject
import java.net.URI

/**
 * Tasks created from the in-app browser's "download this file" carry the media link itself (and the headers the page's
 * player used). There is nothing to extract: this turns that stored link into the same [ResolvedMedia] shape the
 * downloader already understands.
 */
object DirectMedia {

    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")
    val DOWNLOADABLE_EXTENSIONS = setOf("mp4", "m4v", "webm", "mov") + AUDIO_EXTENSIONS

    /** File extension from the URL path, lower-case, or "mp4" when the path has none (many CDNs serve video without one). */
    fun extensionOf(url: String): String {
        val path = try { URI(url).path.orEmpty() } catch (e: Exception) { url.substringBefore('?') }
        val ext = path.substringAfterLast('.', "").lowercase()
        return if (ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) ext else "mp4"
    }

    fun isAudioUrl(url: String) = extensionOf(url) in AUDIO_EXTENSIONS

    fun encodeHeaders(headers: Map<String, String>): String = JSONObject(headers as Map<*, *>).toString()

    fun decodeHeaders(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val o = JSONObject(json)
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** Null when the task is not a direct download. */
    fun fromTask(task: DownloadTaskEntity): ResolvedMedia? {
        val url = task.directUrl ?: return null
        val ext = extensionOf(url)
        val headers = decodeHeaders(task.directHeaders)
        val title = task.title.orEmpty()
        return if (ext in AUDIO_EXTENSIONS) {
            ResolvedMedia(
                title = title, durationSeconds = null, videoStreams = emptyList(),
                audioStreams = listOf(
                    StreamOption(label = "الأصلية", mimeType = "audio/$ext", approxSizeBytes = null, streamUrl = url,
                        fileExtension = ext, itag = 0, headers = headers)
                )
            )
        } else {
            ResolvedMedia(
                title = title, durationSeconds = null,
                videoStreams = listOf(
                    StreamOption(label = "الأصلية", mimeType = "video/$ext", approxSizeBytes = null, streamUrl = url,
                        fileExtension = ext, itag = 0, headers = headers)
                ),
                audioStreams = emptyList()
            )
        }
    }
}
