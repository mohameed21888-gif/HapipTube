package com.hapiptube.app

import com.hapiptube.app.data.download.SpeedMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedMeterTest {
    @Test fun noSpeedUntilTwoSamples() {
        val m = SpeedMeter()
        assertNull(m.bytesPerSecond())
        m.add(0, 0)
        assertNull(m.bytesPerSecond())
    }

    @Test fun steadyRate() {
        val m = SpeedMeter()
        m.add(0, 0); m.add(1000, 1_000_000); m.add(2000, 2_000_000)
        assertEquals(1_000_000L, m.bytesPerSecond())
        assertEquals(8L, m.etaSeconds(2_000_000, 10_000_000))
    }

    @Test fun oldSamplesFallOutOfTheWindow() {
        val m = SpeedMeter(windowMs = 3000)
        m.add(0, 0); m.add(1000, 10_000_000)          // fast start
        m.add(10_000, 10_000_000); m.add(12_000, 10_200_000) // slow now
        assertEquals(100_000L, m.bytesPerSecond())
    }

    @Test fun unknownTotalOrStalledGivesNoEta() {
        val m = SpeedMeter()
        m.add(0, 0); m.add(1000, 500)
        assertNull(m.etaSeconds(500, null))
        val s = SpeedMeter()
        s.add(0, 100); s.add(2000, 100)
        assertEquals(0L, s.bytesPerSecond())
        assertNull(s.etaSeconds(100, 1000))
    }

    @Test fun restartClearsHistory() {
        val m = SpeedMeter()
        m.add(0, 0); m.add(1000, 5_000_000)
        m.add(2000, 0)
        assertNull(m.bytesPerSecond())
    }
}
