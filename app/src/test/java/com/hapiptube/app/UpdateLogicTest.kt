package com.hapiptube.app

import com.hapiptube.app.data.update.ReleaseAsset
import com.hapiptube.app.data.update.ReleaseInfo
import com.hapiptube.app.data.update.UpdateLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
    private val repo = "me/app"
    private fun asset(name: String, host: String = "https://github.com/$repo/releases/download/b/") =
        ReleaseAsset(name, host + name, 10L, null)

    @Test fun offersOnlyStrictlyNewerWellNamedApk() {
        val rel = ReleaseInfo("t", listOf(asset("HapipTube-9-arm64-v8a.apk")))
        assertEquals(9, UpdateLogic.pickOffer(rel, repo, 8)?.versionCode)
        assertNull(UpdateLogic.pickOffer(rel, repo, 9))
        assertNull(UpdateLogic.pickOffer(rel, repo, 10))
    }

    @Test fun refusesWrongNamesAndForeignHosts() {
        assertNull(UpdateLogic.pickOffer(ReleaseInfo("t", listOf(asset("HapipTube-9-x86.apk"))), repo, 1))
        assertNull(UpdateLogic.pickOffer(ReleaseInfo("t", listOf(asset("HapipTube-9-arm64-v8a.apk", "https://evil.example/"))), repo, 1))
        // prefix trick: another repo whose name starts with ours
        assertNull(UpdateLogic.pickOffer(ReleaseInfo("t", listOf(asset("HapipTube-9-arm64-v8a.apk", "https://github.com/me/app.evil/releases/download/b/"))), repo, 1))
    }

    @Test fun picksTheHighestOfSeveral() {
        val rel = ReleaseInfo("t", listOf(asset("HapipTube-5-arm64-v8a.apk"), asset("HapipTube-12-arm64-v8a.apk")))
        assertEquals(12, UpdateLogic.pickOffer(rel, repo, 1)?.versionCode)
    }

    @Test fun oversizedVersionNumbersDoNotCrash() {
        val rel = ReleaseInfo("t", listOf(asset("HapipTube-99999999999-arm64-v8a.apk")))
        assertNull(UpdateLogic.pickOffer(rel, repo, 1))
    }

    @Test fun digestParsing() {
        val hex = "a".repeat(64)
        assertEquals(hex, UpdateLogic.parseDigest("sha256:$hex"))
        assertNull(UpdateLogic.parseDigest("sha1:$hex"))
        assertNull(UpdateLogic.parseDigest("sha256:zz"))
        assertNull(UpdateLogic.parseDigest(null))
    }

    @Test fun repoValidation() {
        assertTrue(UpdateLogic.isValidRepo("owner/name"))
        assertFalse(UpdateLogic.isValidRepo("owner/name/extra"))
        assertFalse(UpdateLogic.isValidRepo("owner/na me"))
        assertFalse(UpdateLogic.isValidRepo(""))
    }
}
