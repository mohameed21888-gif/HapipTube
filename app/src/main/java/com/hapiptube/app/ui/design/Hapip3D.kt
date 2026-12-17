package com.hapiptube.app.ui.design

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hapiptube.app.ui.theme.Hapip

/**
 * Phase 2 look (D-005 / X-18): buttons and cards that read as raised, lit objects: a light-to-dark gradient, a bright rim on
 * the top edge, a soft coloured shadow, and a press that sinks them. Pure Compose drawing: no blur, no extra libraries.
 * Each design keeps its own character: amber = glossy and warm, ink = restrained and crisp, glass = translucent with a glow.
 */

private data class Depth(val lift: Float, val shadow: Dp, val rimAlpha: Float, val fillAlpha: Float)

private fun depthOf(design: DesignId) = when (design) {
    DesignId.AMBER -> Depth(lift = 0.22f, shadow = 8.dp, rimAlpha = 0.55f, fillAlpha = 1f)
    DesignId.INK -> Depth(lift = 0.10f, shadow = 4.dp, rimAlpha = 0.30f, fillAlpha = 1f)
    DesignId.GLASS -> Depth(lift = 0.16f, shadow = 6.dp, rimAlpha = 0.45f, fillAlpha = 0.86f)
}

private fun lighten(c: Color, f: Float) = lerp(c, Color.White, f)
private fun darken(c: Color, f: Float) = lerp(c, Color.Black, f)

/** A raised, lit button in the accent colour. Same call shape as Material's Button. */
@Composable
fun HapipButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color? = null,
    shape: Shape = MaterialTheme.shapes.medium,
    content: @Composable RowScope.() -> Unit
) {
    val extras = Hapip.extras
    val depth = depthOf(extras.design)
    val base = containerColor ?: extras.accent
    val onBase = contentColor ?: MaterialTheme.colorScheme.onPrimary
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val elevation by animateDpAsState(if (pressed || !enabled) 1.dp else depth.shadow, tween(90), label = "hapipButtonElevation")
    val sink by animateDpAsState(if (pressed && enabled) 2.dp else 0.dp, tween(90), label = "hapipButtonSink")

    val fill = if (enabled) {
        Brush.verticalGradient(listOf(lighten(base, depth.lift), base, darken(base, depth.lift * 0.7f)))
    } else {
        val dead = extras.palette.surface2
        Brush.verticalGradient(listOf(lighten(dead, 0.05f), dead))
    }
    val rim = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = if (enabled) depth.rimAlpha else 0.10f), Color.Transparent, Color.Black.copy(alpha = if (enabled) 0.22f else 0.06f))
    )
    Row(
        modifier = modifier
            .graphicsLayer { translationY = sink.toPx() }
            .shadow(elevation, shape, ambientColor = base.copy(alpha = 0.45f), spotColor = base)
            .clip(shape)
            .background(fill, shape)
            .border(BorderStroke(1.dp, rim), shape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides (if (enabled) onBase else extras.palette.muted)) { content() }
    }
}

/** The quiet sibling: a lit surface with a rim, no accent fill. */
@Composable
fun HapipOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = MaterialTheme.shapes.medium,
    content: @Composable RowScope.() -> Unit
) {
    val extras = Hapip.extras
    val depth = depthOf(extras.design)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val elevation by animateDpAsState(if (pressed || !enabled) 0.dp else depth.shadow / 2, tween(90), label = "hapipOutlinedElevation")
    val surface = extras.palette.surface2
    val fill = Brush.verticalGradient(listOf(lighten(surface, if (extras.palette.isDark) 0.06f else 0.5f), surface))
    val rim = Brush.verticalGradient(listOf(extras.accent.copy(alpha = if (enabled) 0.85f else 0.25f), extras.palette.line))
    Row(
        modifier = modifier
            .shadow(elevation, shape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = extras.accent.copy(alpha = 0.5f))
            .clip(shape)
            .background(fill, shape)
            .border(BorderStroke(1.dp, rim), shape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 44.dp)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides (if (enabled) extras.accent else extras.palette.muted)) { content() }
    }
}

/**
 * A lit panel: a gentle top-to-bottom gradient, a bright hairline along the top edge and a soft shadow. Use for cards and rows.
 * [selected] adds an accent rim so a chosen row stands out.
 */
@Composable
fun Modifier.hapipPanel(shape: Shape = MaterialTheme.shapes.medium, selected: Boolean = false): Modifier {
    val extras = Hapip.extras
    val depth = depthOf(extras.design)
    val surface = if (selected) extras.palette.surface2 else extras.palette.surface
    val top = lighten(surface, if (extras.palette.isDark) 0.05f else 0.6f)
    val rim = if (selected) {
        Brush.verticalGradient(listOf(extras.accent, extras.accent.copy(alpha = 0.35f)))
    } else {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = if (extras.palette.isDark) 0.14f else 0.8f), extras.palette.line))
    }
    return this
        .shadow(if (selected) depth.shadow / 2 else depth.shadow / 3, shape, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = if (selected) extras.accent.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.35f))
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, surface)), shape)
        .border(BorderStroke(if (selected) 1.5.dp else 1.dp, rim), shape)
}
