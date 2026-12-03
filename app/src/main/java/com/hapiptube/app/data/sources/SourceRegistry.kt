package com.hapiptube.app.data.sources

import java.net.URI

/**
 * Hybrid sources (SKILL.md §3): every source declares what it can do in a Capability Manifest, and the UI/repository
 * decide from that, never from a guess. Two rules from the project's fixed limits apply here:
 *  - A source is never advertised as working until it was tested on a real device ([Source.verifiedOnDevice]).
 *  - Connectors are DECLARATIVE signed data (data/connectors). There is deliberately no remote code path: SKILL.md forbids
 *    executing unsigned code from the internet; a downloaded connector is only accepted with a valid ECDSA signature.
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
            notes = "صوت فقط. بعض المسارات متاحة كـ HLS فقط ولن تظهر للتنزيل المباشر. المقاطع المحمية أو المدفوعة غير مدعومة."
        ),
        Source(
            id = "bandcamp", displayName = "Bandcamp",
            hosts = listOf("bandcamp.com"),
            capabilities = setOf(Capability.STREAM_AUDIO, Capability.DOWNLOAD, Capability.PLAYLIST),
            verifiedOnDevice = false,
            notes = "صوت فقط (المعاينة المتاحة للعامة). الألبومات بتتعامل كقائمة تشغيل."
        ),
        // Platforms handled by signed connectors (phase 3). All experimental: nothing here was tested on a real device yet,
        // and these sites change often, so a connector update (Settings > Connectors) is the expected maintenance.
        Source("tiktok", "TikTok", listOf("tiktok.com"), setOf(Capability.DOWNLOAD), false, "تجريبي: فيديوهات عامة فقط، وقد يتوقف عند تغيير الموقع. التحديث من الإعدادات > الموصّلات."),
        Source("instagram", "Instagram", listOf("instagram.com"), setOf(Capability.DOWNLOAD), false, "تجريبي: المنشورات والريلز العامة فقط. الحسابات الخاصة غير مدعومة."),
        Source("facebook", "Facebook", listOf("facebook.com", "fb.watch"), setOf(Capability.DOWNLOAD), false, "تجريبي: الفيديوهات العامة فقط. الفيديوهات الخاصة غير مدعومة (SKILL.md §4)."),
        Source("x", "X (تويتر)", listOf("x.com", "twitter.com"), setOf(Capability.DOWNLOAD), false, "تجريبي: تغريدات الفيديو العامة.")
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

    private const val MAX_TEXT = 20_000 // a shared text longer than this is not a "link with a comment"

    fun firstUrl(text: String?): String? =
        text?.take(MAX_TEXT)?.let { urlPattern.find(it)?.value?.trimEnd(*trailing) }?.takeIf { it.isNotBlank() }
}
