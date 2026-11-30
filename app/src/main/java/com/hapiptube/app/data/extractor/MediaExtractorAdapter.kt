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

    enum class LinkKind { SINGLE, PLAYLIST, UNSUPPORTED }

    data class PlaylistItem(val url: String, val title: String)

    data class ResolvedPlaylist(val title: String, val items: List<PlaylistItem>, val truncated: Boolean)

    data class ResolvedMedia(
        val title: String,
        val durationSeconds: Long?,
        val videoStreams: List<StreamOption>,
        val audioStreams: List<StreamOption>
    )

    data class StreamOption(
        val label: String,       // e.g. "720p", "128kbps"
        val mimeType: String,
        val approxSizeBytes: Long?,
        val streamUrl: String,
        /** File suffix WITHOUT the dot ("mp4", "webm", "m4a"), from the stream's real container. */
        val fileExtension: String = "bin",
        /** Average audio bitrate in kbps when the source reports it; used to pick the best audio stream. */
        val bitrateKbps: Int? = null
    )

    companion object {
        const val DEFAULT_MAX_PLAYLIST_ITEMS = 200
    }

    class UnsupportedSourceException(message: String) : Exception(message)
    class ExtractionFailedException(message: String, cause: Throwable? = null) : Exception(message, cause)
}
