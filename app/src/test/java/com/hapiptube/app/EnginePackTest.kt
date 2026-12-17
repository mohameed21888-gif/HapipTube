package com.hapiptube.app

import com.hapiptube.app.data.engine.EnginePack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EnginePackTest {
    private val sha = "a".repeat(64)
    private fun manifest(v: String = "2026.12.01", s: String = sha, size: Long = 3_000_000, fmt: Int = 1) =
        """{"format":$fmt,"ytdlp_version":"$v","sha256":"$s","size":$size}""".toByteArray()

    @Test fun parsesAGoodManifest() {
        val m = EnginePack.parseManifest(manifest())
        assertEquals("2026.12.01", m.version); assertEquals(sha, m.sha256); assertEquals(3_000_000L, m.size)
    }

    @Test fun rejectsBadManifests() {
        listOf(
            manifest(fmt = 2), manifest(v = "latest"), manifest(v = "2026.12"), manifest(s = "xyz"),
            manifest(s = "A".repeat(63)), manifest(size = 0), manifest(size = EnginePack.MAX_SIZE + 1), "{}".toByteArray()
        ).forEach {
            try { EnginePack.parseManifest(it); fail("accepted: " + String(it)) } catch (e: IllegalArgumentException) { /* expected */ }
        }
    }

    @Test fun acceptsNightlyStyleVersion() {
        assertEquals("2026.12.01.123456", EnginePack.parseManifest(manifest(v = "2026.12.01.123456")).version)
    }

    @Test fun versionOrder() {
        assertTrue(EnginePack.compareVersions("2026.12.02", "2026.12.01") > 0)
        assertTrue(EnginePack.compareVersions("2026.12.01.5", "2026.12.01") > 0)
        assertTrue(EnginePack.compareVersions("2026.2.1", "2026.10.1") < 0)   // numeric, not text order
        assertEquals(0, EnginePack.compareVersions("2026.12.01", "2026.12.01.0"))
    }

    @Test fun neverDowngradesAndInstallsWhenNothingInstalled() {
        assertTrue(EnginePack.isNewer("2026.12.01", null))
        assertTrue(EnginePack.isNewer("2026.12.01", ""))
        assertTrue(EnginePack.isNewer("2026.12.02", "2026.12.01"))
        assertFalse(EnginePack.isNewer("2026.12.01", "2026.12.01"))
        assertFalse(EnginePack.isNewer("2026.11.30", "2026.12.01"))
    }

    @Test fun sha256OfKnownText() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", EnginePack.sha256Hex("abc".toByteArray()))
    }
}
