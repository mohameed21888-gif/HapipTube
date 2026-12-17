package com.hapiptube.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.hapiptube.app.ui.design.Accent
import com.hapiptube.app.ui.design.DesignId
import com.hapiptube.app.ui.design.EffectiveMode
import com.hapiptube.app.ui.design.Palette
import com.hapiptube.app.ui.design.Palettes
import com.hapiptube.app.ui.design.ThemeMode
import com.hapiptube.app.ui.design.UiSettings

/** Tokens the Material colour scheme has no slot for (muted text, hairline, "ok" green, the design itself). */
data class HapipExtras(val palette: Palette, val accent: Color, val design: DesignId)

private val LocalHapip = staticCompositionLocalOf<HapipExtras> { error("HapipTubeTheme missing") }

object Hapip {
    val extras: HapipExtras
        @Composable get() = LocalHapip.current
}

/**
 * Applies the active design (A ink / B amber / C glass), brightness (system/dark/light/pure black) and accent from
 * [UiSettings]. The UI is Arabic, so it is laid out right-to-left whatever the phone's language is.
 */
@Composable
fun HapipTubeTheme(content: @Composable () -> Unit) {
    val design by UiSettings.design.collectAsState()
    val mode by UiSettings.mode.collectAsState()
    val accentChoice by UiSettings.accent.collectAsState()
    val systemDark = isSystemInDarkTheme()

    val effective = when (mode) {
        ThemeMode.DARK -> EffectiveMode.DARK
        ThemeMode.LIGHT -> EffectiveMode.LIGHT
        ThemeMode.BLACK -> EffectiveMode.BLACK
        ThemeMode.SYSTEM -> if (systemDark) EffectiveMode.DARK else EffectiveMode.LIGHT
    }
    val palette = Palettes.of(design, effective)
    val accent = (accentChoice ?: Accent.defaultFor(design)).color
    val onAccent = Color(0xFF1A1208)

    val scheme = if (palette.isDark) {
        darkColorScheme(
            primary = accent, onPrimary = onAccent,
            primaryContainer = palette.surface2, onPrimaryContainer = palette.text,
            secondary = accent, onSecondary = onAccent,
            secondaryContainer = palette.surface2, onSecondaryContainer = palette.text,
            background = palette.bg, onBackground = palette.text,
            surface = palette.surface, onSurface = palette.text,
            surfaceVariant = palette.surface2, onSurfaceVariant = palette.muted,
            outline = palette.line, outlineVariant = palette.line,
            surfaceContainerLowest = palette.bg, surfaceContainerLow = palette.surface,
            surfaceContainer = palette.surface, surfaceContainerHigh = palette.surface2, surfaceContainerHighest = palette.surface2
        )
    } else {
        lightColorScheme(
            primary = accent, onPrimary = onAccent,
            primaryContainer = palette.surface2, onPrimaryContainer = palette.text,
            secondary = accent, onSecondary = onAccent,
            secondaryContainer = palette.surface2, onSecondaryContainer = palette.text,
            background = palette.bg, onBackground = palette.text,
            surface = palette.surface, onSurface = palette.text,
            surfaceVariant = palette.surface2, onSurfaceVariant = palette.muted,
            outline = palette.line, outlineVariant = palette.line,
            surfaceContainerLowest = palette.bg, surfaceContainerLow = palette.surface,
            surfaceContainer = palette.surface, surfaceContainerHigh = palette.surface2, surfaceContainerHighest = palette.surface2
        )
    }

    // Status/navigation bar icons must contrast with the theme (the system only knows light/dark of the phone).
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            val controller = WindowCompat.getInsetsController(w, view)
            controller.isAppearanceLightStatusBars = !palette.isDark
            controller.isAppearanceLightNavigationBars = !palette.isDark
        }
    }

    val r = design.cornerDp
    val shapes = Shapes(
        extraSmall = RoundedCornerShape((r * 0.35f).dp),
        small = RoundedCornerShape((r * 0.55f).dp),
        medium = RoundedCornerShape((r * 0.8f).dp),
        large = RoundedCornerShape(r.dp),
        extraLarge = RoundedCornerShape((r + 8).dp)
    )

    CompositionLocalProvider(
        LocalHapip provides HapipExtras(palette, accent, design),
        LocalLayoutDirection provides LayoutDirection.Rtl
    ) {
        MaterialTheme(colorScheme = scheme, shapes = shapes, typography = typographyFor(design)) {
            // Batch 1 (dark-mode invisible text): outside a Material Surface/Scaffold, LocalContentColor stays at its default
            // (black), so every plain Text was black-on-dark in dark mode. Set it once for the whole tree.
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
        }
    }
}
