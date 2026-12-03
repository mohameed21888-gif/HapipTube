package com.hapiptube.app

import com.hapiptube.app.data.download.Mp3Quality
import org.junit.Assert.assertEquals
import org.junit.Test

class Mp3QualityTest {
    @Test fun knownValuesAreKept() {
        assertEquals(96, Mp3Quality.parse("96"))
        assertEquals(320, Mp3Quality.parse(" 320 "))
    }

    @Test fun unknownOrBrokenValuesFallBackToDefault() {
        assertEquals(Mp3Quality.DEFAULT, Mp3Quality.parse(null))
        assertEquals(Mp3Quality.DEFAULT, Mp3Quality.parse(""))
        assertEquals(Mp3Quality.DEFAULT, Mp3Quality.parse("abc"))
        assertEquals(Mp3Quality.DEFAULT, Mp3Quality.parse("1080p"))
        assertEquals(Mp3Quality.DEFAULT, Mp3Quality.parse("64"))
    }
}
