package com.hapiptube.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Placeholder "custom-from-scratch" palette per HapipTube_SKILL.md §6 (luxurious dark + soft 3D
// lighting). These are starting values, not a final design-token set — Phase 2 (UX/UI) owns the
// real palette decision and should replace this file rather than extend it ad hoc.
private val CopperAccent = Color(0xFFB87333)
private val DeepCharcoal = Color(0xFF14141A)
private val CopperAccentDim = Color(0xFF8A5A28)

private val HapipTubeDarkScheme = darkColorScheme(
    primary = CopperAccent,
    secondary = CopperAccentDim,
    background = DeepCharcoal,
    surface = Color(0xFF1E1E26)
)

@Composable
fun HapipTubeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // Dark-first per the agreed identity; light/auto variants are a Phase 2 task, not stubbed here
    // to avoid guessing a palette nobody has approved yet.
    MaterialTheme(
        colorScheme = HapipTubeDarkScheme,
        content = content
    )
}
