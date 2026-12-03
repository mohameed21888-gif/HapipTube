package com.hapiptube.app.ui.screens

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Subtitles
import com.hapiptube.app.player.SubtitleParser
import com.hapiptube.app.player.SubtitleStore
import androidx.compose.runtime.produceState
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.hapiptube.app.player.PipState
import com.hapiptube.app.player.PlayerConnection
import com.hapiptube.app.player.PlayerPrefs
import com.hapiptube.app.player.SleepTimer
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
    val context = LocalContext.current
    val inPip by PipState.inPip.collectAsState()
    val sleepEnds by SleepTimer.endsAtMillis.collectAsState()
    var stopAfter by remember { mutableStateOf(PlayerPrefs.stopAfterCurrent(context)) }
    var sleepMenu by remember { mutableStateOf(false) }
    var itemId by remember { mutableStateOf(controller.currentMediaItem?.mediaId.orEmpty()) }
    var subtitlesVersion by remember { mutableIntStateOf(0) } // bumped after attach/remove so the cues reload
    var subtitlesOn by remember { mutableStateOf(true) }
    var subtitleNote by remember { mutableStateOf<String?>(null) }
    val cues by produceState(emptyList<com.hapiptube.app.player.Cue>(), itemId, subtitlesVersion) {
        value = if (itemId.isEmpty()) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SubtitleStore.load(context, itemId) }
    }
    val pickSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && itemId.isNotEmpty()) {
            subtitleNote = try { SubtitleStore.import(context, itemId, uri); subtitlesVersion++; subtitlesOn = true; null } catch (e: Exception) { e.message ?: "تعذّر قراءة الترجمة" }
        }
    }

    // Tell MainActivity whether leaving the app should shrink the player into a picture-in-picture window.
    LaunchedEffect(isPlaying, videoRatio) {
        PipState.eligible = isPlaying && videoRatio != null
        videoRatio?.let { PipState.aspect = it }
    }
    DisposableEffect(Unit) { onDispose { PipState.eligible = false } }

    DisposableEffect(controller) {
        fun refresh() {
            title = controller.mediaMetadata.title?.toString().orEmpty()
            itemId = controller.currentMediaItem?.mediaId.orEmpty()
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
    LaunchedEffect(isPlaying, seeking, cues.isNotEmpty()) {
        while (isPlaying && !seeking) {
            positionMs = controller.currentPosition
            delay(if (cues.isNotEmpty()) 200 else 500)
        }
        if (!seeking) positionMs = controller.currentPosition
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(if (inPip) 0.dp else 16.dp),
        verticalArrangement = if (inPip) Arrangement.Center else Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!hasMedia) {
            Text("لا يوجد شيء قيد التشغيل. اختر من المكتبة.")
            return@Column
        }

        videoRatio?.let { ratio ->
            Box(Modifier.fillMaxWidth().aspectRatio(ratio)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) = controller.setVideoSurface(holder.surface)
                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                                override fun surfaceDestroyed(holder: SurfaceHolder) = controller.clearVideoSurface()
                            })
                        }
                    }
                )
                SubtitleOverlay(cues, positionMs, subtitlesOn, Modifier.align(Alignment.BottomCenter))
            }
        }

        if (inPip) return@Column // picture-in-picture window: the video alone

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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column {
                TextButton(onClick = { sleepMenu = true }) {
                    Icon(Icons.Filled.Bedtime, contentDescription = null)
                    Text(sleepEnds?.let { "المؤقت: " + "%d د".format(((it - System.currentTimeMillis()) / 60_000L + 1).coerceAtLeast(1)) } ?: "مؤقت النوم")
                }
                DropdownMenu(expanded = sleepMenu, onDismissRequest = { sleepMenu = false }) {
                    listOf(15, 30, 45, 60, 90).forEach { m ->
                        DropdownMenuItem(text = { Text("بعد $m دقيقة") }, onClick = { SleepTimer.start(controller, m); sleepMenu = false })
                    }
                    if (sleepEnds != null) DropdownMenuItem(text = { Text("إلغاء المؤقت") }, onClick = { SleepTimer.cancel(); sleepMenu = false })
                }
            }
            if (videoRatio != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                TextButton(onClick = { (context as? android.app.Activity)?.let { PipState.enter(it) } }) {
                    Icon(Icons.Filled.PictureInPictureAlt, contentDescription = null)
                    Text("نافذة عائمة")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { pickSubtitle.launch(arrayOf("*/*")) }, enabled = itemId.isNotEmpty()) {
                Icon(Icons.Filled.Subtitles, contentDescription = null)
                Text(if (cues.isEmpty()) "إضافة ترجمة" else "تغيير الترجمة")
            }
            if (cues.isNotEmpty()) {
                TextButton(onClick = { subtitlesOn = !subtitlesOn }) { Text(if (subtitlesOn) "إخفاء" else "إظهار") }
                TextButton(onClick = { SubtitleStore.remove(context, itemId); subtitlesVersion++ }) { Text("حذف") }
            }
        }
        subtitleNote?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("لا تكمل التشغيل بعد انتهاء هذا العنصر", Modifier.weight(1f))
            Switch(checked = stopAfter, onCheckedChange = { stopAfter = it; PlayerPrefs.setStopAfterCurrent(context, it) })
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

/** Draws the current subtitle line over the video: white text on a dark box so it stays readable on any picture. */
@Composable
private fun SubtitleOverlay(cues: List<com.hapiptube.app.player.Cue>, positionMs: Long, enabled: Boolean, modifier: Modifier) {
    if (!enabled || cues.isEmpty()) return
    val cue = SubtitleParser.cueAt(cues, positionMs) ?: return
    Text(
        text = cue.text,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 8.dp).background(Color(0xAA000000)).padding(horizontal = 8.dp, vertical = 2.dp)
    )
}
