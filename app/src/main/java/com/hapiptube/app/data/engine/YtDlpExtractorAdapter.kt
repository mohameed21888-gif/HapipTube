package com.hapiptube.app.data.engine

import android.content.Context
import com.hapiptube.app.data.extractor.MediaExtractorAdapter
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.ExtractionFailedException
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.LinkKind
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.PlaylistItem
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.ResolvedMedia
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.ResolvedPlaylist
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads links of ANY platform through the universal engine (Batch 2). It only describes what is available; the engine
 * itself later downloads the chosen option (see [StreamOption.engineFormat]).
 *
 * Quality model: one option per picture height found ("1080p", "720p"...), each downloading the best picture of at most
 * that height merged with the best sound. That is how the user "chooses the quality" on every platform, including ones
 * whose files are HLS playlists (X, TikTok, Facebook) that the app's own downloader cannot fetch.
 */
class YtDlpExtractorAdapter(private val context: Context) : MediaExtractorAdapter {

    override fun classify(url: String): LinkKind =
        if (url.startsWith("http://", true) || url.startsWith("https://", true)) LinkKind.SINGLE else LinkKind.UNSUPPORTED

    override suspend fun resolve(url: String): ResolvedMedia {
        val json = try {
            YtDlpEngine.info(context, url)
        } catch (e: YtDlpEngine.EngineException) {
            if (e.kind == YtDlpEngine.Kind.NETWORK) throw java.io.IOException(e.message)
            throw ExtractionFailedException(e.message.orEmpty(), e)
        }
        if (json.optString("_type") == "playlist") throw MediaExtractorAdapter.PlaylistLinkException(url)
        return toResolved(json)
    }

    override suspend fun resolvePlaylist(url: String, maxItems: Int): ResolvedPlaylist {
        val json = try {
            YtDlpEngine.info(context, url, flat = true, maxItems = maxItems + 1)
        } catch (e: YtDlpEngine.EngineException) {
            throw ExtractionFailedException(e.message.orEmpty(), e)
        }
        val entries: JSONArray = json.optJSONArray("entries") ?: JSONArray()
        val items = ArrayList<PlaylistItem>()
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            val link = e.optString("webpage_url").ifBlank { e.optString("url") }.takeIf { it.startsWith("http") } ?: continue
            items += PlaylistItem(link, e.optString("title"))
        }
        val truncated = items.size > maxItems
        // A named list (/playlist, /sets/) keeps its own order; a channel/profile page is newest-first.
        val isNamedList = Regex("/(playlist|playlists|sets|set|album|list)[/?=]", RegexOption.IGNORE_CASE).containsMatchIn(url)
        return ResolvedPlaylist(json.optString("title").ifBlank { "قائمة" }, items.take(maxItems), truncated, newestFirst = !isNamedList)
    }

    // The universal engine is for downloading. Search and trending stay with YouTube's own extractor.
    override suspend fun search(query: String): List<MediaExtractorAdapter.VideoCard> = emptyList()
    override suspend fun trending(): List<MediaExtractorAdapter.VideoCard> = emptyList()

    // ------------------------------------------------------------------------------------------------

    internal fun toResolved(json: JSONObject): ResolvedMedia {
        val title = json.optString("title").ifBlank { json.optString("id") }
        val duration = json.optDouble("duration", Double.NaN).takeIf { !it.isNaN() }?.toLong()
        val formats = json.optJSONArray("formats") ?: JSONArray()

        class F(val o: JSONObject) {
            val id = o.optString("format_id")
            val vcodec = o.optString("vcodec", "none")
            val acodec = o.optString("acodec", "none")
            val hasVideo = vcodec != "none" && vcodec.isNotBlank()
            val hasAudio = acodec != "none" && acodec.isNotBlank()
            val height = o.optInt("height", 0)
            val fps = o.optDouble("fps", 0.0).toInt()
            val tbr = o.optDouble("tbr", 0.0)
            val abr = o.optDouble("abr", 0.0)
            val ext = o.optString("ext")
            val protocol = o.optString("protocol")
            val url = o.optString("url")
            val size: Long? = when {
                o.has("filesize") && !o.isNull("filesize") -> o.optLong("filesize")
                o.has("filesize_approx") && !o.isNull("filesize_approx") -> o.optLong("filesize_approx")
                tbr > 0 && duration != null && duration > 0 -> (tbr * 125.0 * duration).toLong()
                else -> null
            }?.takeIf { it > 0 }
            /** A plain https file the phone's player can open directly (not an HLS/DASH playlist). */
            val progressive = protocol.startsWith("http") && !protocol.contains("m3u8") && !protocol.contains("dash") && url.startsWith("http")
            val headers: Map<String, String> = o.optJSONObject("http_headers")?.let { h ->
                h.keys().asSequence().filter { !it.equals("Cookie", true) }.associateWith { h.optString(it) }
            } ?: emptyMap()
        }

        val all = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }.map { F(it) }
        val videos = all.filter { it.hasVideo && it.height > 0 }
        val audioOnly = all.filter { it.hasAudio && !it.hasVideo }
        val bestAudioOnly = audioOnly.maxWithOrNull(compareBy<F>({ it.abr }, { it.tbr }))
        val audioSize = bestAudioOnly?.size ?: 0L

        val videoOptions = ArrayList<StreamOption>()
        val heights = videos.map { it.height }.distinct().sortedDescending()
        for (h in heights) {
            val atHeight = videos.filter { it.height == h }
            val best = atHeight.maxWithOrNull(compareBy<F>({ it.fps }, { it.tbr })) ?: continue
            val muxed = atHeight.filter { it.hasAudio && it.progressive }.maxByOrNull { it.tbr }
            val needsAudio = !best.hasAudio
            val size = best.size?.plus(if (needsAudio) audioSize else 0L)
            // Prefer a broadly compatible picture (H.264) when the site has one, but never fail when it has none.
            val selector = "bv*[height<=$h][vcodec^=avc]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/b"
            videoOptions += StreamOption(
                label = "${h}p", mimeType = "video/mp4", approxSizeBytes = size,
                streamUrl = muxed?.url.orEmpty(), fileExtension = "mp4", itag = h, videoOnly = false,
                height = h, fps = best.fps, codec = null, headers = muxed?.headers ?: emptyMap(),
                engineFormat = selector
            )
        }
        if (videoOptions.isEmpty() && all.any { it.hasVideo || it.hasAudio }) {
            // The site gives no picture sizes at all (some embeds): offer one "original" file.
            val any = all.filter { it.hasVideo }.maxByOrNull { it.tbr } ?: all.firstOrNull()
            videoOptions += StreamOption(
                label = "الأصلية", mimeType = "video/mp4", approxSizeBytes = any?.size,
                streamUrl = if (any?.hasAudio == true && any.hasVideo && any.progressive) any.url else "",
                fileExtension = "mp4", itag = 0, videoOnly = false, engineFormat = "b/bv*+ba"
            )
        }

        val audioOptions = ArrayList<StreamOption>()
        if (bestAudioOnly != null) {
            audioOptions += StreamOption(
                label = if (bestAudioOnly.abr > 0) "${bestAudioOnly.abr.toInt()}kbps" else "صوت",
                mimeType = if (bestAudioOnly.ext == "m4a") "audio/mp4" else "audio/${bestAudioOnly.ext.ifBlank { "mp4" }}",
                approxSizeBytes = bestAudioOnly.size,
                streamUrl = if (bestAudioOnly.progressive) bestAudioOnly.url else "",
                fileExtension = bestAudioOnly.ext.ifBlank { "m4a" }, bitrateKbps = bestAudioOnly.abr.toInt().takeIf { it > 0 },
                itag = 1, headers = bestAudioOnly.headers,
                // m4a first (what the M4A choice and the MP3 encoder both handle best), then whatever is best.
                engineFormat = "ba[ext=m4a]/ba/b"
            )
        }
        return ResolvedMedia(title, duration, videoOptions, audioOptions, json.optString("thumbnail").takeIf { it.startsWith("http") })
    }
}
