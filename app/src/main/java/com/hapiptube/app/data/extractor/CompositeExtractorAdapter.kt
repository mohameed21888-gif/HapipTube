package com.hapiptube.app.data.extractor

import android.content.Context
import com.hapiptube.app.data.connectors.ConnectorEngine
import com.hapiptube.app.data.connectors.ConnectorStore
import com.hapiptube.app.data.engine.YtDlpExtractorAdapter

/**
 * Routes a link to the right engine (Batch 2, ADR D-028):
 *  1. NewPipeExtractor for what it knows best: YouTube, SoundCloud, Bandcamp (also search and trending).
 *  2. The universal engine (yt-dlp) for EVERY other site: Facebook, X, TikTok, Instagram, Vimeo, Reddit, and so on.
 *  3. The old signed JSON connectors only as a fallback when the universal engine fails on a platform that has one.
 * A failure in one engine never affects links that another engine handles.
 */
class CompositeExtractorAdapter(
    private val core: MediaExtractorAdapter,
    private val universal: MediaExtractorAdapter,
    private val store: ConnectorStore,
    private val engine: ConnectorEngine
) : MediaExtractorAdapter by core {

    private fun coreHandles(url: String) = core.classify(url) != MediaExtractorAdapter.LinkKind.UNSUPPORTED

    /** True when this link goes to the universal engine rather than NewPipe. */
    fun usesUniversalEngine(url: String): Boolean = !coreHandles(url) && universal.classify(url) != MediaExtractorAdapter.LinkKind.UNSUPPORTED

    override suspend fun resolve(url: String): MediaExtractorAdapter.ResolvedMedia {
        if (coreHandles(url)) return core.resolve(url)
        try {
            return universal.resolve(url)
        } catch (e: MediaExtractorAdapter.PlaylistLinkException) {
            throw e
        } catch (e: MediaExtractorAdapter.ExtractionFailedException) {
            val connector = store.forUrl(url) ?: throw e
            return try {
                engine.run(connector, url)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (fallback: Exception) {
                throw e // the universal engine's message is the more useful one
            }
        }
    }

    override fun classify(url: String): MediaExtractorAdapter.LinkKind {
        val c = core.classify(url)
        return if (c != MediaExtractorAdapter.LinkKind.UNSUPPORTED) c else universal.classify(url)
    }

    override suspend fun resolvePlaylist(url: String, maxItems: Int): MediaExtractorAdapter.ResolvedPlaylist =
        if (core.classify(url) == MediaExtractorAdapter.LinkKind.PLAYLIST) core.resolvePlaylist(url, maxItems)
        else universal.resolvePlaylist(url, maxItems)

    companion object {
        fun create(context: Context): MediaExtractorAdapter =
            CompositeExtractorAdapter(NewPipeExtractorAdapter(), YtDlpExtractorAdapter(context.applicationContext), ConnectorStore.getInstance(context), ConnectorEngine())
    }
}
