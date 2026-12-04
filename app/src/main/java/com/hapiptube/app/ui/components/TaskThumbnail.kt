package com.hapiptube.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hapiptube.app.ui.theme.Hapip

/**
 * The picture for a download row. Audio items get a small music-note badge over the picture (and a bigger note when the
 * source gave no picture), so a song is never mistaken for a video.
 */
@Composable
fun TaskThumbnail(thumbnailUrl: String?, isAudio: Boolean, modifier: Modifier = Modifier) {
    Box(modifier) {
        Thumbnail(thumbnailUrl, Modifier.fillMaxWidth())
        if (thumbnailUrl.isNullOrBlank()) {
            Icon(
                if (isAudio) Icons.Filled.MusicNote else Icons.Filled.PlayCircleOutline,
                contentDescription = null,
                tint = Hapip.extras.palette.muted,
                modifier = Modifier.align(Alignment.Center).size(28.dp)
            )
        }
        if (isAudio) {
            Box(
                Modifier.align(Alignment.TopStart).padding(4.dp).clip(CircleShape).background(Color(0xB3000000)).padding(4.dp)
            ) {
                Icon(Icons.Filled.MusicNote, contentDescription = "صوت", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}
