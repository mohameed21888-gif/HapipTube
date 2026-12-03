package com.hapiptube.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.selectable
import com.hapiptube.app.ui.design.NavStyle
import com.hapiptube.app.ui.theme.Hapip

data class NavTab(val label: String, val icon: ImageVector)

/**
 * The bottom navigation in the active design's shape: floating capsule (amber), classic full-width bar (ink) or
 * floating translucent capsule with a hairline border (glass). "Glass" is drawn with translucency + border only:
 * real blur is a banned feature (performance/battery), see D-020.
 */
@Composable
fun AppNav(style: NavStyle, tabs: List<NavTab>, selected: Int, onSelect: (Int) -> Unit) {
    val extras = Hapip.extras
    when (style) {
        NavStyle.CLASSIC_BAR -> NavigationBar {
            tabs.forEachIndexed { i, tab ->
                NavigationBarItem(
                    selected = selected == i,
                    onClick = { onSelect(i) },
                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                    label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
        NavStyle.FLOATING_CAPSULE, NavStyle.FLOATING_GLASS -> {
            val glass = style == NavStyle.FLOATING_GLASS
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = if (glass) extras.palette.surface.copy(alpha = 0.88f) else extras.palette.surface2,
                border = if (glass) BorderStroke(1.dp, extras.palette.line) else null,
                shadowElevation = if (glass) 0.dp else 8.dp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEachIndexed { i, tab ->
                        val on = selected == i
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(26.dp))
                                .background(if (on) extras.accent.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent)
                                .selectable(selected = on, role = Role.Tab, onClick = { onSelect(i) })
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(tab.icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = if (on) extras.accent else extras.palette.muted)
                            Text(tab.label, style = MaterialTheme.typography.labelSmall, color = if (on) extras.accent else extras.palette.muted, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
