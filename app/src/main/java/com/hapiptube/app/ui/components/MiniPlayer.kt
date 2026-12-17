package com.hapiptube.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.hapiptube.app.player.PlayerConnection
import com.hapiptube.app.ui.theme.Hapip
import com.hapiptube.app.ui.design.hapipPanel
import androidx.compose.foundation.layout.Box

/** True while something is loaded in the player (the mini bar is visible then). Used to keep lists clear of a floating bar. */
@Composable
fun rememberHasMedia(): Boolean {
    val controller by PlayerConnection.getInstance(LocalContext.current).controller.collectAsState()
    val c = controller ?: return false
    var has by remember(c) { mutableStateOf(c.mediaItemCount > 0) }
    DisposableEffect(c) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { has = c.mediaItemCount > 0 }
        }
        c.addListener(listener)
        has = c.mediaItemCount > 0
        onDispose { c.removeListener(listener) }
    }
    return has
}

/** Slim "now playing" bar above the navigation; hidden when nothing is loaded. Tap opens the full player. */
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val controller by PlayerConnection.getInstance(LocalContext.current).controller.collectAsState()
    val c = controller ?: return
    var title by remember(c) { mutableStateOf(c.mediaMetadata.title?.toString().orEmpty()) }
    var playing by remember(c) { mutableStateOf(c.isPlaying) }
    var hasMedia by remember(c) { mutableStateOf(c.mediaItemCount > 0) }

    DisposableEffect(c) {
        fun refresh(p: MediaController) {
            title = p.mediaMetadata.title?.toString().orEmpty()
            playing = p.isPlaying
            hasMedia = p.mediaItemCount > 0
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = refresh(c)
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refresh(c)
        }
        c.addListener(listener)
        refresh(c)
        onDispose { c.removeListener(listener) }
    }

    if (!hasMedia) return
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).hapipPanel(MaterialTheme.shapes.large).clickable(onClick = onOpen)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title.ifBlank { "قيد التشغيل" }, maxLines = 1, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { if (c.isPlaying) c.pause() else c.play() }) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (playing) "إيقاف مؤقت" else "تشغيل")
            }
        }
    }
}
