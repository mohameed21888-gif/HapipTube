package com.hapiptube.app

import com.hapiptube.app.data.sources.LinkExtractor
import com.hapiptube.app.data.sources.SourceRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LinkExtractorTest {
    @Test fun findsLinkInsideSharedText() {
        assertEquals("https://youtu.be/abc", LinkExtractor.firstUrl("شوف ده https://youtu.be/abc، حلو"))
        assertEquals("https://youtu.be/abc", LinkExtractor.firstUrl("see https://youtu.be/abc."))
    }

    @Test fun rejectsNonWebSchemesAndEmptyInput() {
        assertNull(LinkExtractor.firstUrl("file:///sdcard/x.mp4"))
        assertNull(LinkExtractor.firstUrl("content://media/1"))
        assertNull(LinkExtractor.firstUrl("intent://x#Intent;end"))
        assertNull(LinkExtractor.firstUrl(null))
        assertNull(LinkExtractor.firstUrl(""))
    }

    @Test fun ignoresLinksBeyondTheTextLimit() {
        assertNull(LinkExtractor.firstUrl("a".repeat(20_001) + " https://youtu.be/abc"))
    }

    @Test fun registryMatchesRealHostsOnly() {
        assertNotNull(SourceRegistry.forUrl("https://www.youtube.com/watch?v=1"))
        assertNotNull(SourceRegistry.forUrl("https://m.facebook.com/x"))
        assertNull(SourceRegistry.forUrl("https://notyoutube.com/watch"))
        assertNull(SourceRegistry.forUrl("https://youtube.com.evil.io/watch"))
        assertNull(SourceRegistry.forUrl("not a url"))
    }
}
