package com.hapiptube.app.ui.screens

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.hapiptube.app.player.PlayerConnection
import kotlinx.coroutines.delay

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)

/** "Watch & Listen" tab: video surface (when the item has video) + transport controls for whatever is playing. */
@Composable
fun PlayerScreen() {
    val controller by PlayerConnection.getInstance(LocalContext.current).controller.collectAsState()
    val c = controller
    if (c == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("جارٍ تجهيز المشغّل...")
        }
        return
    }
    PlayerContent(c)
}

@Composable
private fun PlayerContent(controller: MediaController) {
    // Snapshot of the controller's state, refreshed from its events (the controller is not Compose-observable).
    var title by remember { mutableStateOf(controller.mediaMetadata.title?.toString().orEmpty()) }
    var isPlaying by remember { mutableStateOf(controller.isPlaying) }
    var hasMedia by remember { mutableStateOf(controller.mediaItemCount > 0) }
    var repeatMode by remember { mutableStateOf(controller.repeatMode) }
    var speed by remember { mutableStateOf(controller.playbackParameters.speed) }
    var videoRatio by remember { mutableStateOf<Float?>(null) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var seeking by remember { mutableStateOf(false) }

    DisposableEffect(controller) {
        fun refresh() {
            title = controller.mediaMetadata.title?.toString().orEmpty()
            isPlaying = controller.isPlaying
            hasMedia = controller.mediaItemCount > 0
            repeatMode = controller.repeatMode
            speed = controller.playbackParameters.speed
            val size = controller.videoSize
            videoRatio = if (size.width > 0 && size.height > 0) size.width.toFloat() / size.height else null
            durationMs = controller.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = refresh()
        }
        controller.addListener(listener)
        refresh()
        onDispose { controller.removeListener(listener) }
    }

    // Poll the position twice a second while playing; cheaper and simpler than per-frame callbacks.
    LaunchedEffect(isPlaying, seeking) {
        while (isPlaying && !seeking) {
            positionMs = controller.currentPosition
            delay(500)
        }
        if (!seeking) positionMs = controller.currentPosition
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!hasMedia) {
            Text("مفيش حاجة شغّالة. اختار من المكتبة.")
            return@Column
        }

        videoRatio?.let { ratio ->
            AndroidView(
                modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                factory = { context ->
                    SurfaceView(context).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) = controller.setVideoSurface(holder.surface)
                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                            override fun surfaceDestroyed(holder: SurfaceHolder) = controller.clearVideoSurface()
                        })
                    }
                }
            )
        }

        Text(title, maxLines = 2)

        Slider(
            value = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
            onValueChange = { fraction -> seeking = true; positionMs = (fraction * durationMs).toLong() },
            onValueChangeFinished = { controller.seekTo(positionMs); seeking = false },
            enabled = durationMs > 0,
            modifier = Modifier.fillMaxWidth()
        )
        Text(formatTime(positionMs) + " / " + formatTime(durationMs))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { controller.seekToPrevious() }) { Icon(Icons.Filled.SkipPrevious, contentDescription = "السابق") }
            IconButton(onClick = { if (isPlaying) controller.pause() else controller.play() }) {
                Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (isPlaying) "إيقاف مؤقت" else "تشغيل")
            }
            IconButton(onClick = { controller.seekToNext() }) { Icon(Icons.Filled.SkipNext, contentDescription = "التالي") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                controller.repeatMode = when (repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }) {
                Icon(
                    if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                    contentDescription = when (repeatMode) {
                        Player.REPEAT_MODE_OFF -> "التكرار: مطفي"
                        Player.REPEAT_MODE_ALL -> "تكرار الكل"
                        else -> "تكرار الحالي"
                    }
                )
            }
            Text(when (repeatMode) { Player.REPEAT_MODE_OFF -> "بدون تكرار"; Player.REPEAT_MODE_ALL -> "تكرار الكل"; else -> "تكرار الحالي" })
            TextButton(onClick = {
                val next = SPEEDS[(SPEEDS.indexOfFirst { it == speed } + 1).mod(SPEEDS.size)]
                controller.setPlaybackSpeed(next)
            }) { Text("السرعة ${speed}x") }
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
