package com.hapiptube.app.data.download

/** MP3 bitrates the user can pick (D-016 item 2). Stored in the task's `requestedQuality` as the plain number, e.g. "192". */
object Mp3Quality {
    val CHOICES: List<Int> = listOf(96, 128, 192, 320)
    const val DEFAULT: Int = 128

    /** Anything unknown or out of the list falls back to [DEFAULT], so an old task or a bad value never breaks encoding. */
    fun parse(stored: String?): Int = stored?.trim()?.toIntOrNull()?.takeIf { it in CHOICES } ?: DEFAULT

    fun describe(kbps: Int): String = when (kbps) {
        96 -> "صغيرة الحجم"
        128 -> "جيدة (الافتراضية)"
        192 -> "عالية"
        320 -> "أعلى جودة، حجم أكبر"
        else -> ""
    }
}
