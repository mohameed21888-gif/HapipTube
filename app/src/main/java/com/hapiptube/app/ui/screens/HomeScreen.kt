package com.hapiptube.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hapiptube.app.data.sources.SharedLinkInbox
import com.hapiptube.app.player.PlayerConnection

/**
 * Placeholder shell for the app's main structure (HapipTube_SKILL.md §3):
 * الرئيسية/التنزيلات، المكتبة والمشغل، مركز المشاهدة والاستماع، الإعدادات.
 * Each tab is a stub — real screens land in Phase 4 onward, one at a time.
 */
@Composable
fun HomeScreen() {
    var selectedTab by remember { mutableIntStateOf(0) }

    // A link shared from another app always lands on the downloads tab, wherever the user was.
    val sharedLink by SharedLinkInbox.link.collectAsState()
    LaunchedEffect(sharedLink) { if (sharedLink != null) selectedTab = 0 }

    val tabs = listOf(
        TabItem("التنزيلات", Icons.Filled.CloudDownload),
        TabItem("المكتبة", Icons.Filled.LibraryMusic),
        TabItem("مشاهدة واستماع", Icons.Filled.Headphones),
        TabItem("الإعدادات", Icons.Filled.Settings)
    )

    UpdateDialog()

    // Connect to the playback service at startup so the first tap on a track is never dropped.
    val appContext = LocalContext.current
    LaunchedEffect(Unit) { PlayerConnection.getInstance(appContext) }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (selectedTab == 0) {
                DownloadsScreen()
            } else if (selectedTab == 1) {
                LibraryScreen(onPlayStarted = { selectedTab = 2 })
            } else if (selectedTab == 2) {
                PlayerScreen()
            } else if (selectedTab == 3) {
                SourcesScreen()
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = "HapipTube — " + tabs[selectedTab].label + " (قيد البناء)")
                }
            }
        }
    }
}

private data class TabItem(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
