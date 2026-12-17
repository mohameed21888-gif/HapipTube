package com.hapiptube.app.data.download

/** File and folder names that are safe on every filesystem, plus the playlist number prefix ("007 - "). Pure Kotlin. */
object FileNames {

    /** Removes characters illegal on common filesystems and caps the length (255-byte name limit). */
    fun sanitize(raw: String, maxChars: Int = 80): String {
        val cleaned = raw
            // \p{Cf} = invisible format characters, incl. the right-to-left override used to fake file extensions.
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}\\p{Cf}]"), "_")
            .trim()
            .trim('.')
            .let { truncateCodePoints(it, maxChars) }
            .trim()
        return cleaned.ifBlank { "media" }
    }

    /** Cuts to at most [max] characters WITHOUT splitting an emoji (a lone half of a surrogate pair breaks file names). */
    fun truncateCodePoints(s: String, max: Int): String =
        if (s.codePointCount(0, s.length) <= max) s else s.substring(0, s.offsetByCodePoints(0, max))

    /** 1-based [index] zero-padded to the width of [total] (at least 2): 7 of 120 -> "007", 3 of 9 -> "03". */
    fun number(index: Int, total: Int): String =
        index.toString().padStart(maxOf(2, total.toString().length), '0')
}
