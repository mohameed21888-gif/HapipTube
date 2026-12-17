package com.hapiptube.app

import com.hapiptube.app.data.engine.YtDlpEngine
import com.hapiptube.app.data.engine.YtDlpEngine.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/** Batch 2: yt-dlp's English error text must map to a reason the user can act on. Pure JVM. */
class YtDlpErrorMappingTest {
    private fun kind(msg: String) = YtDlpEngine.classify(RuntimeException(msg)).kind

    @Test fun unsupportedUrl() = assertEquals(Kind.UNSUPPORTED_URL, kind("ERROR: Unsupported URL: https://example.com/x"))
    @Test fun loginRequired() = assertEquals(Kind.LOGIN_REQUIRED, kind("ERROR: [facebook] This video requires login. Use --cookies"))
    @Test fun privateVideo() = assertEquals(Kind.PRIVATE, kind("ERROR: [instagram] Private video. Sign in if you've been granted access"))
    @Test fun rateLimited() = assertEquals(Kind.RATE_LIMITED, kind("ERROR: HTTP Error 429: Too Many Requests"))
    @Test fun unavailable() = assertEquals(Kind.UNAVAILABLE, kind("ERROR: Video unavailable"))
    @Test fun engineBroken() = assertEquals(Kind.ENGINE_BROKEN, kind("ERROR: Unable to extract uploader id; please report this issue"))
    @Test fun network() = assertEquals(Kind.NETWORK, kind("ERROR: Unable to download webpage: <urlopen error timed out>"))
    @Test fun unknownFallsBack() = assertEquals(Kind.OTHER, kind("something odd"))
}
