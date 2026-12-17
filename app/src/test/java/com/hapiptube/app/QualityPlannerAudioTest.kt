package com.hapiptube.app

import com.hapiptube.app.data.download.QualityPlanner
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QualityPlannerAudioTest {
    private fun a(id: String?, kind: String?, kbps: Int) = StreamOption(
        label = "${kbps}kbps", mimeType = "audio/mp4", approxSizeBytes = kbps * 1000L, streamUrl = "u$id$kbps",
        fileExtension = "m4a", bitrateKbps = kbps, audioTrack = kind, audioTrackId = id
    )

    private val streams = listOf(a("en", "ORIGINAL", 128), a("ar", "DUBBED", 256), a("en", "ORIGINAL", 64))

    @Test fun originalWinsOverHigherBitrateDub() {
        assertEquals("en", QualityPlanner.bestAudio(streams, preferM4a = true)?.audioTrackId)
    }

    @Test fun chosenTrackIsHonoured() {
        assertEquals("ar", QualityPlanner.bestAudio(streams, preferM4a = true, trackId = "ar")?.audioTrackId)
    }

    @Test fun unknownTrackFallsBackToOriginal() {
        assertEquals("en", QualityPlanner.bestAudio(streams, preferM4a = true, trackId = "zz")?.audioTrackId)
    }

    @Test fun sourcesWithoutTrackInfoKeepEverything() {
        val plain = listOf(a(null, null, 96), a(null, null, 160))
        assertEquals(160, QualityPlanner.bestAudio(plain, preferM4a = true)?.bitrateKbps)
    }

    @Test fun onlyDubbedAvailableStillWorks() {
        assertEquals("ar", QualityPlanner.bestAudio(listOf(a("ar", "DUBBED", 128)), preferM4a = true)?.audioTrackId)
        assertNull(QualityPlanner.bestAudio(emptyList(), preferM4a = true))
    }
}
