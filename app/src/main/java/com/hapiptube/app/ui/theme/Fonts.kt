package com.hapiptube.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.hapiptube.app.R
import com.hapiptube.app.ui.design.DesignId

/**
 * One Arabic font per design, bundled in the APK (SIL Open Font License, see design/fonts-licenses):
 *  - ink   -> IBM Plex Sans Arabic (static Regular/Medium/Bold)
 *  - amber -> Readex Pro (variable weight)
 *  - glass -> Noto Sans Arabic (variable weight)
 * Variable fonts apply the weight axis on Android 8+; on 7.x they fall back to the font's default weight.
 */
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int): FontFamily = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { w ->
        Font(res, w, variationSettings = FontVariation.Settings(FontVariation.weight(w.weight)))
    }
)

private val plex = FontFamily(
    Font(R.font.ibm_plex_arabic_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_arabic_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_arabic_bold, FontWeight.Bold)
)
private val readex by lazy { variable(R.font.readex_pro) }
private val noto by lazy { variable(R.font.noto_sans_arabic) }

fun fontFamilyFor(design: DesignId): FontFamily = when (design) {
    DesignId.INK -> plex
    DesignId.AMBER -> readex
    DesignId.GLASS -> noto
}

fun typographyFor(design: DesignId): Typography {
    val f = fontFamilyFor(design)
    val d = Typography()
    return Typography(
        displayLarge = d.displayLarge.copy(fontFamily = f), displayMedium = d.displayMedium.copy(fontFamily = f), displaySmall = d.displaySmall.copy(fontFamily = f),
        headlineLarge = d.headlineLarge.copy(fontFamily = f), headlineMedium = d.headlineMedium.copy(fontFamily = f), headlineSmall = d.headlineSmall.copy(fontFamily = f),
        titleLarge = d.titleLarge.copy(fontFamily = f), titleMedium = d.titleMedium.copy(fontFamily = f), titleSmall = d.titleSmall.copy(fontFamily = f),
        bodyLarge = d.bodyLarge.copy(fontFamily = f), bodyMedium = d.bodyMedium.copy(fontFamily = f), bodySmall = d.bodySmall.copy(fontFamily = f),
        labelLarge = d.labelLarge.copy(fontFamily = f), labelMedium = d.labelMedium.copy(fontFamily = f), labelSmall = d.labelSmall.copy(fontFamily = f)
    )
}
