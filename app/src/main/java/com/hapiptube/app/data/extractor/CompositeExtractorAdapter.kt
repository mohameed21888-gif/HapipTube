package com.hapiptube.app.data.extractor

import android.content.Context
import com.hapiptube.app.data.connectors.ConnectorEngine
import com.hapiptube.app.data.connectors.ConnectorStore

/**
 * Routes a link to the right engine: a signed connector when one handles the address (X, TikTok, Instagram, Facebook),
 * otherwise NewPipeExtractor (YouTube, SoundCloud, Bandcamp). Each connector is isolated: when one platform's recipe
 * breaks, only links of that platform fail.
 */
class CompositeExtractorAdapter(
    private val core: MediaExtractorAdapter,
    private val store: ConnectorStore,
    private val engine: ConnectorEngine
) : MediaExtractorAdapter by core {

    override suspend fun resolve(url: String): MediaExtractorAdapter.ResolvedMedia {
        val connector = store.forUrl(url) ?: return core.resolve(url)
        return engine.run(connector, url)
    }

    override fun classify(url: String): MediaExtractorAdapter.LinkKind =
        if (store.forUrl(url) != null) MediaExtractorAdapter.LinkKind.SINGLE else core.classify(url)

    companion object {
        fun create(context: Context): MediaExtractorAdapter =
            CompositeExtractorAdapter(NewPipeExtractorAdapter(), ConnectorStore.getInstance(context), ConnectorEngine())
    }
}
