package com.hapiptube.app.data.extractor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * Phase 2 POC implementation (Candidate A, D-009 in HapipTube_INSTRUCTIONS.md).
 *
 * NewPipe.init(NewPipeDownloaderImpl()) must have already run (HapipTubeApp.onCreate) before
 * resolve() is called -- this class does not check that itself, by design: initialization is an
 * app-lifecycle concern, not something every call site should re-verify.
 */
class NewPipeExtractorAdapter : MediaExtractorAdapter {

    override suspend fun resolve(url: String): MediaExtractorAdapter.ResolvedMedia =
        withContext(Dispatchers.IO) {
            val info: StreamInfo = try {
                StreamInfo.getInfo(url)
            } catch (e: ExtractionException) {
                throw MediaExtractorAdapter.ExtractionFailedException(
                    "تعذر استخراج بيانات الرابط - المصدر غيّر شكله أو الرابط غير مدعوم", e
                )
            }
            // IOException is deliberately NOT caught here: it propagates as-is so the worker can tell
            // "network problem, retry later" apart from "this link can never work".

            MediaExtractorAdapter.ResolvedMedia(
                title = info.name.orEmpty(),
                durationSeconds = info.duration.takeIf { it > 0 },
                // YouTube (visionOS client) gives mostly adaptive formats: picture-only streams in videoOnlyStreams plus
                // separate audio. Reading videoStreams alone (muxed) was the root cause of "no quality available".
                videoStreams = (info.videoStreams.orEmpty() + info.videoOnlyStreams.orEmpty()).mapNotNull(::toVideoOption),
                audioStreams = info.audioStreams.orEmpty().mapNotNull(::toAudioOption),
                thumbnailUrl = info.thumbnails.orEmpty().maxByOrNull { it.height }?.url
            )
        }

    override fun classify(url: String): MediaExtractorAdapter.LinkKind = try {
        when (NewPipe.getServiceByUrl(url).getLinkTypeByUrl(url)) {
            StreamingService.LinkType.STREAM -> MediaExtractorAdapter.LinkKind.SINGLE
            StreamingService.LinkType.PLAYLIST -> MediaExtractorAdapter.LinkKind.PLAYLIST
            // Channels are not a phase-4 feature (a channel is thousands of items with no clear "download all" meaning).
            else -> MediaExtractorAdapter.LinkKind.UNSUPPORTED
        }
    } catch (e: ExtractionException) {
        MediaExtractorAdapter.LinkKind.UNSUPPORTED
    }

    override suspend fun resolvePlaylist(url: String, maxItems: Int): MediaExtractorAdapter.ResolvedPlaylist =
        withContext(Dispatchers.IO) {
            try {
                val info = PlaylistInfo.getInfo(url)
                val items = ArrayList<MediaExtractorAdapter.PlaylistItem>()
                fun addAll(list: List<org.schabi.newpipe.extractor.stream.StreamInfoItem>?) {
                    for (item in list.orEmpty()) {
                        if (items.size >= maxItems) return
                        items += MediaExtractorAdapter.PlaylistItem(item.url, item.name.orEmpty())
                    }
                }
                addAll(info.relatedItems)

                val service = NewPipe.getService(info.serviceId)
                var page = info.nextPage
                while (page != null && items.size < maxItems) {
                    val next = PlaylistInfo.getMoreItems(service, url, page)
                    addAll(next.items)
                    page = next.nextPage
                }
                // Truncated only if there was genuinely more that we chose not to fetch.
                val truncated = items.size >= maxItems && (page != null || (info.relatedItems?.size ?: 0) > maxItems)
                MediaExtractorAdapter.ResolvedPlaylist(info.name.orEmpty(), items, truncated)
            } catch (e: ExtractionException) {
                throw MediaExtractorAdapter.ExtractionFailedException("تعذر قراءة القائمة - الرابط غير مدعوم أو القائمة خاصة", e)
            }
        }

    override suspend fun search(query: String): List<MediaExtractorAdapter.VideoCard> =
        withContext(Dispatchers.IO) {
            try {
                val extractor = ServiceList.YouTube.getSearchExtractor(query.trim())
                extractor.fetchPage()
                SearchInfo.getInfo(extractor).relatedItems.orEmpty()
                    .filterIsInstance<StreamInfoItem>()
                    .map(::toCard)
            } catch (e: ExtractionException) {
                throw MediaExtractorAdapter.ExtractionFailedException("تعذّر البحث الآن", e)
            }
        }

    override suspend fun trending(): List<MediaExtractorAdapter.VideoCard> =
        withContext(Dispatchers.IO) {
            try {
                val extractor = ServiceList.YouTube.getKioskList().getDefaultKioskExtractor()
                extractor.fetchPage()
                KioskInfo.getInfo(extractor).relatedItems.orEmpty().map(::toCard)
            } catch (e: ExtractionException) {
                throw MediaExtractorAdapter.ExtractionFailedException("قائمة الرائج غير متاحة حاليًا", e)
            }
        }

    private fun toCard(item: StreamInfoItem) = MediaExtractorAdapter.VideoCard(
        url = item.url,
        title = item.name.orEmpty(),
        uploader = item.uploaderName,
        durationSeconds = item.duration.takeIf { it > 0 },
        // A mid-size thumbnail: sharp enough for a list row without downloading the biggest variant.
        thumbnailUrl = item.thumbnails.orEmpty().let { list ->
            (list.firstOrNull { it.height in 150..400 } ?: list.lastOrNull())?.url
        }
    )

    /**
     * Only plain progressive HTTP streams with a real URL can be handed to a straight OkHttp
     * download. DASH/HLS entries carry manifest content (not a file URL) and would download a
     * playlist/manifest instead of media, so they are skipped here, not "tried and failed" later.
     */
    private fun isDirectlyDownloadable(stream: Stream): Boolean =
        stream.isUrl && stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP

    /** The visionOS client's streaming URLs carry "&c=VISIONOS" and are only served to its own User-Agent. */
    private fun userAgentFor(url: String): String? =
        if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) YoutubeParsingHelper.getVisionOsUserAgent(null) else null

    private fun toVideoOption(stream: VideoStream): MediaExtractorAdapter.StreamOption? {
        if (!isDirectlyDownloadable(stream)) return null
        val url = stream.content ?: return null
        // Quality is named by the SHORT side ("1080p" for both 1920x1080 and a vertical 1080x1920 Short). Using the long side made
        // vertical videos look like 1920p and fall outside the default 1080p cap.
        val longSide = stream.height.takeIf { it > 0 }
        // Only portrait video (taller than wide) uses its width; letterboxed/ultra-wide landscape keeps its real height.
        val shortSide = if (stream.width > 0 && longSide != null && longSide > stream.width) stream.width else longSide
        val height = shortSide
            ?: stream.resolution.orEmpty().takeWhile(Char::isDigit).toIntOrNull() ?: 0
        return MediaExtractorAdapter.StreamOption(
            label = stream.resolution.orEmpty().ifBlank { "جودة غير معروفة" },
            mimeType = stream.format?.mimeType.orEmpty(),
            // The size the server itself declares for this stream (YouTube "contentLength"); null when it does not say. Never guessed.
            approxSizeBytes = stream.itagItem?.contentLength?.takeIf { it > 0 },
            streamUrl = url,
            fileExtension = stream.format?.suffix.orEmpty().ifBlank { "mp4" },
            itag = stream.itag,
            videoOnly = stream.isVideoOnly,
            height = height,
            fps = stream.fps.coerceAtLeast(0),
            codec = stream.codec,
            userAgent = userAgentFor(url)
        )
    }

    private fun toAudioOption(stream: AudioStream): MediaExtractorAdapter.StreamOption? {
        if (!isDirectlyDownloadable(stream)) return null
        val url = stream.content ?: return null
        val kbps = stream.averageBitrate.takeIf { it > 0 }
        return MediaExtractorAdapter.StreamOption(
            label = kbps?.let { "${it}kbps" } ?: "جودة صوت غير معروفة",
            mimeType = stream.format?.mimeType.orEmpty(),
            approxSizeBytes = stream.itagItem?.contentLength?.takeIf { it > 0 },
            streamUrl = url,
            fileExtension = stream.format?.suffix.orEmpty().ifBlank { "m4a" },
            bitrateKbps = kbps,
            itag = stream.itag,
            codec = stream.codec,
            userAgent = userAgentFor(url),
            // Multi-language videos: which track this is (compared by name, so a renamed constant cannot break compilation).
            audioTrack = stream.audioTrackType?.name,
            audioTrackId = stream.audioTrackId,
            audioLanguage = stream.audioLocale?.getDisplayLanguage(java.util.Locale("ar"))?.takeIf { it.isNotBlank() }
                ?: stream.audioTrackName?.takeIf { it.isNotBlank() }
        )
    }
}
