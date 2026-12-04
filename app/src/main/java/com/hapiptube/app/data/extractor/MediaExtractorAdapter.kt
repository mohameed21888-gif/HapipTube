package com.hapiptube.app.data.extractor

/**
 * Isolation boundary required by HapipTube_SKILL.md §5: no part of the app ever calls
 * NewPipeExtractor or yt-dlp directly. Everything goes through this interface, so swapping the
 * underlying engine (or running both during the Phase-1 POC) touches only this package.
 */
interface MediaExtractorAdapter {

    suspend fun resolve(url: String): ResolvedMedia

    /** Cheap, offline classification of a pasted link (no network): single video, playlist, or not usable. */
    fun classify(url: String): LinkKind

    /** Lists a playlist's videos (paginated internally), capped at [maxItems] so a 5,000-video playlist can't flood the queue. */
    suspend fun resolvePlaylist(url: String, maxItems: Int = DEFAULT_MAX_PLAYLIST_ITEMS): ResolvedPlaylist

    /** Searches the default platform (YouTube) by name; first page only. */
    suspend fun search(query: String): List<VideoCard>

    /** The platform's trending list. May throw [ExtractionFailedException] when the platform no longer offers one. */
    suspend fun trending(): List<VideoCard>

    /** One entry in a search/trending list (enough to show a row and to start a download from [url]). */
    data class VideoCard(
        val url: String,
        val title: String,
        val uploader: String?,
        val durationSeconds: Long?,
        val thumbnailUrl: String?
    )

    enum class LinkKind { SINGLE, PLAYLIST, UNSUPPORTED }

    data class PlaylistItem(val url: String, val title: String)

    data class ResolvedPlaylist(val title: String, val items: List<PlaylistItem>, val truncated: Boolean)

    data class ResolvedMedia(
        val title: String,
        val durationSeconds: Long?,
        val videoStreams: List<StreamOption>,
        val audioStreams: List<StreamOption>,
        /** Picture link for the lists, when the source offers one. */
        val thumbnailUrl: String? = null
    )

    data class StreamOption(
        val label: String,       // e.g. "720p", "128kbps"
        val mimeType: String,
        val approxSizeBytes: Long?,
        val streamUrl: String,
        /** File suffix WITHOUT the dot ("mp4", "webm", "m4a"), from the stream's real container. */
        val fileExtension: String = "bin",
        /** Average audio bitrate in kbps when the source reports it; used to pick the best audio stream. */
        val bitrateKbps: Int? = null,
        /** Stable id of this stream inside the source (YouTube itag); used to find the SAME stream again after a URL refresh. */
        val itag: Int = -1,
        /** True when the stream carries picture only (YouTube adaptive formats) and must be merged with an audio stream. */
        val videoOnly: Boolean = false,
        val height: Int = 0,
        val fps: Int = 0,
        /** Codec string from the source ("avc1.640028", "vp09.00.40.08", "mp4a.40.2", "opus"), when known. */
        val codec: String? = null,
        /** Some sources (YouTube visionOS client) reject downloads that do not carry the client's own User-Agent. */
        val userAgent: String? = null,
        /** Extra request headers some sources need to serve the file (Referer, Cookie...). */
        val headers: Map<String, String> = emptyMap()
    ) {
        /** Everything the downloader must send with every request for this stream. */
        fun requestHeaders(): Map<String, String> = buildMap {
            userAgent?.let { put("User-Agent", it) }
            putAll(headers)
        }
    }

    companion object {
        const val DEFAULT_MAX_PLAYLIST_ITEMS = 200
    }

    class UnsupportedSourceException(message: String) : Exception(message)
    class ExtractionFailedException(message: String, cause: Throwable? = null) : Exception(message, cause)
}
