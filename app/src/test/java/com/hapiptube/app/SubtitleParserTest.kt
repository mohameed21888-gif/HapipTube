package com.hapiptube.app

import com.hapiptube.app.player.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleParserTest {
    @Test fun parsesSrtWithCrlfAndTags() {
        val srt = "1\r\n00:00:01,000 --> 00:00:03,500\r\n<i>مرحبا</i>\r\n\r\n2\r\n00:00:04,000 --> 00:00:05,000\r\nسطر\r\nثان\r\n"
        val cues = SubtitleParser.parse(srt)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)
        assertEquals("مرحبا", cues[0].text)
        assertEquals("سطر\nثان", cues[1].text)
    }

    @Test fun parsesVttAndIgnoresBadCues() {
        val vtt = "WEBVTT\n\n00:01.000 --> 00:02.000\nhello\n\n00:05.000 --> 00:04.000\nreversed\n"
        val cues = SubtitleParser.parse(vtt)
        assertEquals(1, cues.size)
        assertEquals("hello", cues[0].text)
    }

    @Test fun cueAtFindsTheShowingCue() {
        val cues = SubtitleParser.parse("1\n00:00:01,000 --> 00:00:02,000\nA\n\n2\n00:00:05,000 --> 00:00:06,000\nB\n")
        assertNull(SubtitleParser.cueAt(cues, 500))
        assertEquals("A", SubtitleParser.cueAt(cues, 1500)?.text)
        assertNull(SubtitleParser.cueAt(cues, 3000))
        assertEquals("B", SubtitleParser.cueAt(cues, 5500)?.text)
    }
}
