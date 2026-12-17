package com.hapiptube.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hapiptube.app.data.sources.SharedLinkInbox
import com.hapiptube.app.player.PlayerConnection
import com.hapiptube.app.ui.components.AppNav
import com.hapiptube.app.ui.components.MiniPlayer
import com.hapiptube.app.ui.components.rememberHasMedia
import com.hapiptube.app.ui.components.NavTab
import com.hapiptube.app.ui.design.NavStyle
import com.hapiptube.app.ui.design.UiSettings
import com.hapiptube.app.ui.screens.BrowserScreen
import com.hapiptube.app.ui.screens.DownloadsScreen
import com.hapiptube.app.ui.screens.HomeTab
import com.hapiptube.app.ui.screens.LibraryScreen
import com.hapiptube.app.ui.screens.PlayerScreen
import com.hapiptube.app.ui.screens.SettingsScreen
import com.hapiptube.app.ui.screens.UpdateDialog

private const val TAB_HOME = 0
private const val TAB_DOWNLOADS = 2

/**
 * App frame: five tabs (الرئيسية، المتصفح، التنزيلات، المشغّل، الإعدادات), a mini player above the navigation, and the
 * full player as an overlay (it used to be a tab; "watch & listen" is now reached from the library or the mini player).
 */
@Composable
fun AppShell() {
    var tab by rememberSaveable { mutableIntStateOf(TAB_HOME) }
    var playerOpen by remember { mutableStateOf(false) }
    val design by UiSettings.design.collectAsState()

    // A link shared from another app always lands on Home, wherever the user was.
    val sharedLink by SharedLinkInbox.link.collectAsState()
    LaunchedEffect(sharedLink) { if (sharedLink != null) { tab = TAB_HOME; playerOpen = false } }

    // Tapping a download notification opens the downloads tab.
    val openDownloads by com.hapiptube.app.data.sources.OpenDownloadsInbox.requested.collectAsState()
    LaunchedEffect(openDownloads) {
        if (openDownloads) { tab = TAB_DOWNLOADS; playerOpen = false; com.hapiptube.app.data.sources.OpenDownloadsInbox.consume() }
    }

    // Tapping the playback notification (or opening a media file from another app) shows the full player.
    val openPlayer by com.hapiptube.app.data.sources.OpenPlayerInbox.requested.collectAsState()
    LaunchedEffect(openPlayer) {
        if (openPlayer) { playerOpen = true; com.hapiptube.app.data.sources.OpenPlayerInbox.consume() }
    }

    UpdateDialog()
    // Connect to the playback service at startup so the first tap on a track is never dropped.
    val appContext = LocalContext.current
    LaunchedEffect(Unit) { PlayerConnection.getInstance(appContext) }
    // Silent once-a-day check for newer signed connectors (needs the public key + update repo; otherwise a no-op).
    LaunchedEffect(Unit) { com.hapiptube.app.data.connectors.ConnectorStore.getInstance(appContext).refreshIfDue() }
    // Signed engine update: at most once a day, only if the user left it on, silent unless something actually changes.
    LaunchedEffect(Unit) { com.hapiptube.app.data.engine.EnginePackStore.updateIfDue(appContext) }

    val tabs = listOf(
        NavTab("الرئيسية", Icons.Filled.Home),
        NavTab("المتصفح", Icons.Filled.Language),
        NavTab("التنزيلات", Icons.Filled.Download),
        NavTab("المشغّل", Icons.Filled.VideoLibrary),
        NavTab("الإعدادات", Icons.Filled.Settings)
    )
    val floating = design.nav != NavStyle.CLASSIC_BAR

    // targetSdk 35 = edge-to-edge on Android 15+: keep content clear of the system bars (background drawn first, so the
    // bar areas take the theme colour) and of the keyboard.
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Column(Modifier.fillMaxSize()) {
            // A floating bar sits ON TOP of the content, so the content leaves room for it (X-14: the mini player used to cover the lists).
            val hasMedia = rememberHasMedia()
            val bottomRoom = if (floating) (if (hasMedia) 140.dp else 84.dp) else 0.dp
            Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = bottomRoom)) {
                when (tab) {
                    0 -> HomeTab(onOpenDownloads = { tab = TAB_DOWNLOADS }, onPlayStarted = { playerOpen = true })
                    1 -> BrowserScreen(onPlayStarted = { playerOpen = true })
                    2 -> DownloadsScreen(onPlayStarted = { playerOpen = true })
                    3 -> LibraryScreen(onPlayStarted = { playerOpen = true })
                    else -> SettingsScreen()
                }
            }
            if (!floating) {
                MiniPlayer(onOpen = { playerOpen = true })
                AppNav(design.nav, tabs, tab) { tab = it }
            }
        }
        if (floating) {
            Column(Modifier.align(Alignment.BottomCenter), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                MiniPlayer(onOpen = { playerOpen = true })
                AppNav(design.nav, tabs, tab) { tab = it }
            }
        }
        if (playerOpen) {
            BackHandler { playerOpen = false }
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).pointerInput(Unit) { }) { // swallows taps so they never reach the screen below
                val inPip by com.hapiptube.app.player.PipState.inPip.collectAsState()
                val fullscreen by com.hapiptube.app.player.PipState.fullscreen.collectAsState()
                if (!inPip && !fullscreen) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { playerOpen = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                }
                Box(Modifier.weight(1f)) { PlayerScreen() }
            }
        }
    }
}
