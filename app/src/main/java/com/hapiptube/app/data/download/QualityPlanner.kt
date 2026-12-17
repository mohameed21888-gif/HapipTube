package com.hapiptube.app.data.download

import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption

/**
 * Turns the raw stream lists of a source into the list of qualities the user can pick (D-016 item 1).
 *
 * Pure Kotlin on purpose (no Android classes): device capability and the SDK level are injected, so the
 * selection rules can be exercised on a plain JVM.
 *
 * Rules:
 *  - A muxed stream (picture + sound in one file) is used as is.
 *  - A picture-only stream is paired with the best audio of a compatible container and merged on the device:
 *      MP4  = H.264 video + M4A (AAC) audio   -> what YouTube offers up to 1080p
 *      WebM = VP9/VP8 video + Opus audio      -> what YouTube offers above 1080p (needs MediaMuxer WebM = API 26+)
 *    Anything else (AV1, HEVC...) is skipped rather than "tried and failed" later.
 *  - One entry per resolution (and per high-frame-rate variant); MP4 wins over WebM at the same size.
 */
object QualityPlanner {

    enum class Container { MP4, WEBM, AS_IS }

    data class Plan(
        val label: String,
        val height: Int,
        val fps: Int,
        val video: StreamOption,
        /** Null for a muxed stream. */
        val audio: StreamOption?,
        val container: Container,
        /** True when this phone can decode it ("يناسب هاتفك" badge). */
        val fitsDevice: Boolean
    ) {
        val extension: String
            get() = when (container) {
                Container.MP4 -> "mp4"
                Container.WEBM -> "webm"
                Container.AS_IS -> video.fileExtension
            }

        val mimeType: String
            get() = when (container) {
                Container.MP4 -> "video/mp4"
                Container.WEBM -> "video/webm"
                Container.AS_IS -> video.mimeType.ifBlank { "video/mp4" }
            }

        /** Download size shown to the user: picture + sound as the server declares them, or null when a part is unknown. */
        val approxBytes: Long?
            get() = video.approxSizeBytes?.let { v -> if (audio == null) v else audio.approxSizeBytes?.let { v + it } }

        /** Identifies exactly which streams were chosen, so a resumed task continues the SAME bytes after a URL refresh. */
        val streamKey: String
            get() = "v${video.itag}" + (audio?.let { "+a${it.itag}" } ?: "")
    }

    private const val WEBM_MUXER_MIN_SDK = 26
    const val DEFAULT_MAX_HEIGHT = 1080

    /**
     * Which audio streams may be used: the chosen language track when the user picked one; otherwise the ORIGINAL track.
     * (Before Batch 3 the highest bitrate won regardless of language, which silently picked a dubbed track on some videos.)
     * A source with no track information (everything except multi-language YouTube videos) keeps all its streams.
     */
    fun audioPool(audio: List<StreamOption>, trackId: String? = null): List<StreamOption> {
        if (trackId != null) audio.filter { it.audioTrackId == trackId }.takeIf { it.isNotEmpty() }?.let { return it }
        return audio.filter { it.audioTrack == null || it.audioTrack == "ORIGINAL" }.ifEmpty { audio }
    }

    fun plan(
        video: List<StreamOption>,
        audioAll: List<StreamOption>,
        sdkInt: Int,
        fits: (StreamOption) -> Boolean,
        audioTrackId: String? = null
    ): List<Plan> {
        val audio = audioPool(audioAll, audioTrackId)
        val bestM4a = audio.filter { isM4a(it) }.maxByOrNull { it.bitrateKbps ?: 0 }
        val bestOpus = audio.filter { isWebmAudio(it) }.maxByOrNull { it.bitrateKbps ?: 0 }

        val candidates = ArrayList<Plan>()
        for (v in video) {
            // Picture-only streams must declare their size (they need pairing); a finished file of unknown size
            // (TikTok, X, a browser-found link) is still offered, labelled by the source ("الأصلية").
            val height = v.height.takeIf { it > 0 } ?: if (v.videoOnly) continue else 0
            val fps = v.fps
            val label = when {
                height <= 0 -> v.label
                fps > 30 -> "${height}p$fps"
                else -> "${height}p"
            }
            val ok = fits(v)
            if (!v.videoOnly) {
                candidates += Plan(label, height, fps, v, null, Container.AS_IS, ok)
            } else if (isMp4Avc(v) && bestM4a != null) {
                candidates += Plan(label, height, fps, v, bestM4a, Container.MP4, ok)
            } else if (isWebmVp(v) && bestOpus != null && sdkInt >= WEBM_MUXER_MIN_SDK) {
                candidates += Plan(label, height, fps, v, bestOpus, Container.WEBM, ok)
            }
        }

        return candidates
            .groupBy { if (it.height > 0) it.height * 1000 + (if (it.fps > 30) it.fps else 0) else -it.video.itag - 1 }
            .values
            .map { group ->
                // Playable on this phone first, then the more compatible container (MP4/as-is before WebM).
                group.sortedWith(
                    compareByDescending<Plan> { it.fitsDevice }.thenBy { if (it.container == Container.WEBM) 1 else 0 }
                ).first()
            }
            .sortedWith(compareByDescending<Plan> { it.height }.thenByDescending { it.fps })
    }

    /** Best quality that this phone can play and that is not absurdly large by default; the user can still pick higher. */
    fun defaultPlan(plans: List<Plan>, maxHeight: Int = DEFAULT_MAX_HEIGHT): Plan? =
        plans.filter { it.fitsDevice && it.height <= maxHeight }.maxWithOrNull(compareBy({ it.height }, { it.fps }))
            ?: plans.filter { it.fitsDevice }.minByOrNull { it.height }
            ?: plans.minByOrNull { it.height }

    fun byLabel(plans: List<Plan>, label: String?): Plan? = label?.let { l -> plans.firstOrNull { it.label == l } }

    fun byKey(plans: List<Plan>, key: String?): Plan? = key?.let { k -> plans.firstOrNull { it.streamKey == k } }

    /** Audio-only requests: highest bitrate wins (for MP3 it is the decode source, for M4A the file itself). */
    fun bestAudio(audioAll: List<StreamOption>, preferM4a: Boolean, trackId: String? = null): StreamOption? {
        val audio = audioPool(audioAll, trackId)
        val pool = if (preferM4a) audio.filter { isM4a(it) }.ifEmpty { audio } else audio
        return pool.maxByOrNull { it.bitrateKbps ?: 0 }
    }

    private fun isM4a(a: StreamOption) = a.fileExtension == "m4a" || a.mimeType == "audio/mp4"
    private fun isWebmAudio(a: StreamOption) =
        a.fileExtension == "webm" && (a.codec == null || a.codec.contains("opus", true))

    private fun isMp4Avc(v: StreamOption) =
        v.fileExtension == "mp4" && (v.codec == null || v.codec.startsWith("avc", true))

    private fun isWebmVp(v: StreamOption) =
        v.fileExtension == "webm" && (v.codec == null || v.codec.startsWith("vp9", true) ||
            v.codec.startsWith("vp09", true) || v.codec.startsWith("vp8", true))
}
