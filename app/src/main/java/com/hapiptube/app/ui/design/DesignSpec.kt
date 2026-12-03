package com.hapiptube.app.ui.design

import androidx.compose.ui.graphics.Color

/** Which of the three bundled looks is active (D-018/D-020). All three live inside the APK; none is downloaded. */
enum class DesignId(val storageId: String, val arabicName: String, val cornerDp: Int, val nav: NavStyle) {
    AMBER("amber", "كهرماني (الافتراضي)", 22, NavStyle.FLOATING_CAPSULE),
    INK("ink", "أزرق عميق", 10, NavStyle.CLASSIC_BAR),
    GLASS("glass", "بنفسجي زجاجي", 20, NavStyle.FLOATING_GLASS);

    companion object {
        fun from(id: String?): DesignId = entries.firstOrNull { it.storageId == id } ?: AMBER
    }
}

enum class NavStyle { FLOATING_CAPSULE, CLASSIC_BAR, FLOATING_GLASS }

enum class ThemeMode(val storageId: String, val arabicName: String) {
    SYSTEM("system", "تلقائي (حسب الجهاز)"),
    DARK("dark", "ليلي"),
    LIGHT("light", "نهاري"),
    BLACK("black", "أسود نقي");

    companion object {
        fun from(id: String?): ThemeMode = entries.firstOrNull { it.storageId == id } ?: SYSTEM
    }
}

/** Accent colours the user can pick (shared by all designs). */
enum class Accent(val storageId: String, val arabicName: String, val color: Color) {
    AMBER("amber", "كهرماني", Color(0xFFF0A33A)),
    BLUE("blue", "أزرق", Color(0xFF4C9BFF)),
    VIOLET("violet", "بنفسجي", Color(0xFFA78BFF)),
    GREEN("green", "أخضر", Color(0xFF43D19E)),
    ROSE("rose", "وردي", Color(0xFFFF6B7D));

    companion object {
        fun from(id: String?): Accent? = entries.firstOrNull { it.storageId == id }
        /** Each design's own default accent, used until the user picks one. */
        fun defaultFor(design: DesignId): Accent = when (design) {
            DesignId.AMBER -> AMBER
            DesignId.INK -> BLUE
            DesignId.GLASS -> VIOLET
        }
    }
}

/** Colours of one design in one brightness. Values are taken from the approved HTML previews. */
data class Palette(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    val ok: Color,
    val isDark: Boolean
)

private fun c(hex: Long) = Color(0xFF000000 or hex)

object Palettes {
    fun of(design: DesignId, effective: EffectiveMode): Palette = when (design) {
        DesignId.AMBER -> when (effective) {
            EffectiveMode.DARK -> Palette(c(0x16110D), c(0x231B14), c(0x2D231A), c(0x3A2E22), c(0xF7EFE3), c(0xB6A590), c(0xA3D46F), true)
            EffectiveMode.LIGHT -> Palette(c(0xF9F4EC), c(0xFFFFFF), c(0xF1E7D6), c(0xE6D9C3), c(0x2A1F13), c(0x7B6A55), c(0x4F8D1F), false)
            EffectiveMode.BLACK -> Palette(c(0x000000), c(0x120D08), c(0x1C140C), c(0x2E2214), c(0xF7EFE3), c(0xAD9C86), c(0xA3D46F), true)
        }
        DesignId.INK -> when (effective) {
            EffectiveMode.DARK -> Palette(c(0x0B111C), c(0x121A29), c(0x182236), c(0x243149), c(0xE9EEF8), c(0x8C9BB3), c(0x5BD6A5), true)
            EffectiveMode.LIGHT -> Palette(c(0xF3F5F9), c(0xFFFFFF), c(0xE9EEF6), c(0xD6DEEA), c(0x0F1A2B), c(0x5A6A82), c(0x14935F), false)
            EffectiveMode.BLACK -> Palette(c(0x000000), c(0x0A0F18), c(0x111A29), c(0x1C2740), c(0xEAF0FA), c(0x8393AD), c(0x5BD6A5), true)
        }
        DesignId.GLASS -> when (effective) {
            EffectiveMode.DARK -> Palette(c(0x0C0A1D), c(0x171434), c(0x211D47), Color(0x21FFFFFF), c(0xF1EEFF), c(0xA49FC9), c(0x7FE3C2), true)
            EffectiveMode.LIGHT -> Palette(c(0xECEEFC), c(0xF9F9FF), c(0xFFFFFF), Color(0x29504AA0), c(0x1B1740), c(0x5F5A8E), c(0x12906C), false)
            EffectiveMode.BLACK -> Palette(c(0x000000), c(0x0F0D20), c(0x191535), Color(0x1FFFFFFF), c(0xF1EEFF), c(0x9792BD), c(0x7FE3C2), true)
        }
    }
}

enum class EffectiveMode { DARK, LIGHT, BLACK }

/** What the home tab shows (the 7 modes of the approved preview). */
enum class HomeMode(val code: Int, val arabicName: String, val platforms: Boolean, val recent: Boolean, val trending: Boolean, val search: Boolean) {
    ALL_TRENDING(6, "الكل + الرائج", true, true, true, true),
    SEARCH_PLATFORMS_RECENT(1, "بحث + منصات + آخر التنزيلات", true, true, false, true),
    DOWNLOADS_ONLY(2, "التنزيلات فقط", false, true, false, true),
    PLATFORMS_PASTE(3, "منصات + لصق", true, false, false, true),
    SEARCH_ONLY(4, "بحث فقط", false, false, false, true),
    TRENDING_ONLY(5, "الرائج فقط", false, false, true, true),
    PASTE_RECENT(7, "لصق رابط أو قائمة تشغيل + آخر التنزيلات", false, true, false, false);

    companion object {
        fun from(code: Int): HomeMode = entries.firstOrNull { it.code == code } ?: ALL_TRENDING
    }
}

/** How a link shared from another app is handled (D-016 item 10). */
enum class ShareMode(val storageId: String, val arabicName: String) {
    SHEET("sheet", "نافذة سفلية فوق التطبيق الآخر (التنزيل في الخلفية)"),
    SCREEN("screen", "فتح HapipTube على شاشة الجودات");

    companion object {
        fun from(id: String?): ShareMode = entries.firstOrNull { it.storageId == id } ?: SHEET
    }
}
