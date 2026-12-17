package com.hapiptube.app

import com.hapiptube.app.data.download.FileNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FileNamesTest {
    @Test fun numberPadsToTotalWidth() {
        assertEquals("007", FileNames.number(7, 120))
        assertEquals("03", FileNames.number(3, 9))
        assertEquals("1000", FileNames.number(1000, 1000))
    }
    @Test fun sanitizeRemovesIllegalAndDirectionTricks() {
        val s = FileNames.sanitize("a/b:c*?\u202Egpj.exe")
        assertFalse(s.contains('/')); assertFalse(s.contains(':')); assertFalse(s.contains('\u202E'))
    }
    @Test fun sanitizeBlankFallsBack() = assertEquals("media", FileNames.sanitize("  ..  "))
    @Test fun truncateKeepsEmojiWhole() {
        val s = FileNames.truncateCodePoints("ab😀cd", 3)
        assertEquals("ab😀", s)
    }
}
