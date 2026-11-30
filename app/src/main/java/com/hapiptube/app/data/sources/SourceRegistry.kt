package com.hapiptube.app.data.sources

import java.net.URI

/**
 * Hybrid sources (SKILL.md §3): every source declares what it can do in a Capability Manifest, and the UI/repository
 * decide from that, never from a guess. Two rules from the project's fixed limits apply here:
 *  - A source is never advertised as working until it was tested on a real device ([Source.verifiedOnDevice]).
 *  - Connectors are DECLARATIVE and compiled in. There is deliberately no remote/downloaded code path: SKILL.md forbids
 *    executing unsigned code from the internet, and "signed updatable connectors" stays a later, separately reviewed step.
 */
enum class Capability { STREAM_VIDEO, STREAM_AUDIO, DOWNLOAD, PLAYLIST }

data class Source(
    val id: String,
    val displayName: String,
    /** Host suffixes: "youtube.com" matches www.youtube.com, m.youtube.com, music.youtube.com. */
    val hosts: List<String>,
    val capabilities: Set<Capability>,
    /** Flipped to true only after a real-device test (TRACKING.md). Until then the UI says "not yet tested". */
    val verifiedOnDevice: Boolean,
    val notes: String
) {
    /** True when this app has an extractor for the source. Known-but-unsupported sources have no capabilities. */
    val supported: Boolean get() = capabilities.isNotEmpty()
}

object SourceRegistry {

    val all: List<Source> = listOf(
        Source(
            id = "youtube", displayName = "YouTube",
            hosts = listOf("youtube.com", "youtu.be"),
            capabilities = setOf(Capability.STREAM_VIDEO, Capability.STREAM_AUDIO, Capability.DOWNLOAD, Capability.PLAYLIST),
            verifiedOnDevice = false,
            notes = "الجودة المتاحة للتنزيل المباشر محدودة (فيديو مدمج فقط). يوتيوب بيغيّر حمايته كتير فمتوقع صيانة دورية."
        ),
        // The one extra platform of phase 6: it comes for free with NewPipeExtractor (SKILL.md section 6), no new library.
        Source(
            id = "soundcloud", displayName = "SoundCloud",
            hosts = listOf("soundcloud.com"),
            capabilities = setOf(Capability.STREAM_AUDIO, Capability.DOWNLOAD, Capability.PLAYLIST),
            verifiedOnDevice = false,
            notes = "صوت فقط. بعض المسارات متاحة كـ HLS فقط ومش هتظهر للتنزيل المباشر. المقاطع المحمية أو المدفوعة غير مدعومة."
        ),
        Source(
            id = "bandcamp", displayName = "Bandcamp",
            hosts = listOf("bandcamp.com"),
            capabilities = setOf(Capability.STREAM_AUDIO, Capability.DOWNLOAD, Capability.PLAYLIST),
            verifiedOnDevice = false,
            notes = "صوت فقط (المعاينة المتاحة للعامة). الألبومات بتتعامل كقائمة تشغيل."
        ),
        // Known sites the app can be pointed at (share/open) but has NO extractor for. Listed so the user gets a precise
        // message instead of a vague failure. Each would be its own isolated extractor module in a later phase.
        Source("tiktok", "TikTok", listOf("tiktok.com"), emptySet(), false, "مفيش extractor لها حاليًا. تحتاج وحدة مستقلة وصيانة أكتر (SKILL.md §9.1)."),
        Source("instagram", "Instagram", listOf("instagram.com"), emptySet(), false, "مفيش extractor لها حاليًا. تحتاج وحدة مستقلة وصيانة أكتر (SKILL.md §9.1)."),
        Source("facebook", "Facebook", listOf("facebook.com", "fb.watch"), emptySet(), false, "مفيش extractor لها حاليًا. الفيديوهات الخاصة غير مدعومة أصلًا (SKILL.md §4)."),
        Source("x", "X (تويتر)", listOf("x.com", "twitter.com"), emptySet(), false, "مفيش extractor لها حاليًا.")
    )

    /** The source a URL belongs to, or null if its host is not in the registry (or the text is not a URL). */
    fun forUrl(url: String): Source? {
        val host = hostOf(url) ?: return null
        return all.firstOrNull { source -> source.hosts.any { host == it || host.endsWith(".$it") } }
    }

    private fun hostOf(url: String): String? = try {
        URI(url.trim()).host?.lowercase()
    } catch (e: Exception) {
        null
    }
}

/** Pulls the link out of text another app shared ("Check this out https://youtu.be/xyz ..."). */
object LinkExtractor {
    private val urlPattern = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** Characters that end a sentence but are not part of the URL when they trail it. */
    private val trailing = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '،', '؛', '؟')

    fun firstUrl(text: String?): String? =
        text?.let { urlPattern.find(it)?.value?.trimEnd(*trailing) }?.takeIf { it.isNotBlank() }
}
