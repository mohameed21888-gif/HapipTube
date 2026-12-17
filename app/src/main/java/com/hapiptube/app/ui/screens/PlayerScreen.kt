package com.hapiptube.app.ui.screens

import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.ui.input.pointer.pointerInput
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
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
import com.hapiptube.app.player.PlayerCommands
import com.hapiptube.app.player.EqPresets
import com.hapiptube.app.player.PlayerConnection
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import com.hapiptube.app.player.PlayerPrefs
import com.hapiptube.app.player.SleepTimer
import kotlinx.coroutines.delay

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)

/**
 * A-B repeat: the first tap marks A at the current position, the second marks B, the third clears both. While both are set,
 * playback jumps back to A whenever it reaches B.
 */
private class AbRepeat {
    var a by mutableStateOf<Long?>(null)
    var b by mutableStateOf<Long?>(null)

    fun tap(positionMs: Long) {
        val start = a
        if (start == null) {
            a = positionMs
            return
        }
        if (b == null) {
            if (positionMs > start + 500L) b = positionMs else a = positionMs // B must come after A
            return
        }
        a = null
        b = null
    }

    fun label(): String = when {
        a == null -> "تكرار مقطع (أ-ب)"
        b == null -> "حدد النهاية (ب)"
        else -> "إلغاء تكرار المقطع"
    }
}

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
    val ab = remember { AbRepeat() }
    var skipSilence by remember { mutableStateOf(PlayerPrefs.skipSilence(context)) }
    var eqPreset by remember { mutableIntStateOf(PlayerPrefs.equalizerPreset(context)) }
    var eqMenu by remember { mutableStateOf(false) }
    var queueOpen by remember { mutableStateOf(false) }
    var queue by remember { mutableStateOf<List<String>>(emptyList()) }
    var queueIndex by remember { mutableIntStateOf(controller.currentMediaItemIndex) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragDy by remember { mutableFloatStateOf(0f) }
    var itemId by remember { mutableStateOf(controller.currentMediaItem?.mediaId.orEmpty()) }
    var audioGroups by remember { mutableStateOf<List<Tracks.Group>>(emptyList()) }
    var audioMenu by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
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
            // pixelWidthHeightRatio covers videos with non-square pixels; without it they would look stretched.
            videoRatio = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else null
            audioGroups = controller.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }
            queue = (0 until controller.mediaItemCount).map { controller.getMediaItemAt(it).mediaMetadata.title?.toString().orEmpty().ifBlank { "عنصر ${it + 1}" } }
            queueIndex = controller.currentMediaItemIndex
            durationMs = controller.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = refresh()
        }
        controller.addListener(listener)
        refresh()
        onDispose { controller.removeListener(listener) }
    }

    // A new item starts without a repeat section.
    LaunchedEffect(itemId) { ab.a = null; ab.b = null }
    // A-B repeat checks the position often (a tenth of a second) so the jump back lands close to B.
    LaunchedEffect(isPlaying, ab.a, ab.b) {
        val start = ab.a
        val end = ab.b
        if (start != null && end != null) {
            while (isPlaying) {
                if (controller.currentPosition >= end) controller.seekTo(start)
                delay(100)
            }
        }
    }

    // Poll the position twice a second while playing; cheaper and simpler than per-frame callbacks.
    LaunchedEffect(isPlaying, seeking, cues.isNotEmpty()) {
        while (isPlaying && !seeking) {
            positionMs = controller.currentPosition
            delay(if (cues.isNotEmpty()) 200 else 500)
        }
        if (!seeking) positionMs = controller.currentPosition
    }

    if (fullscreen && videoRatio != null && hasMedia && !inPip) {
        FullscreenPlayer(
            controller, videoRatio ?: 1f, cues, positionMs, subtitlesOn, isPlaying, durationMs, ab,
            onSeek = { positionMs = it; controller.seekTo(it) },
            onExit = { fullscreen = false }
        )
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().then(if (inPip) Modifier else Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())).padding(if (inPip) 0.dp else 16.dp),
        verticalArrangement = if (inPip) Arrangement.Center else Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (!hasMedia) {
            Text("لا يوجد شيء قيد التشغيل. اختر من المكتبة.")
            return@Column
        }

        videoRatio?.let { ratio ->
            VideoSurface(
                controller, ratio, cues, positionMs, subtitlesOn,
                Modifier.fillMaxWidth().aspectRatio(ratio)
            )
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
            IconButton(onClick = { controller.seekTo((controller.currentPosition - 10_000L).coerceAtLeast(0L)) }) { Icon(Icons.Filled.Replay10, contentDescription = "رجوع 10 ثوانٍ") }
            IconButton(onClick = { if (isPlaying) controller.pause() else controller.play() }) {
                Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (isPlaying) "إيقاف مؤقت" else "تشغيل")
            }
            IconButton(onClick = { controller.seekTo(controller.currentPosition + 10_000L) }) { Icon(Icons.Filled.Forward10, contentDescription = "تقديم 10 ثوانٍ") }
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
            if (audioGroups.size > 1) {
                Column {
                    TextButton(onClick = { audioMenu = true }) {
                        Icon(Icons.Filled.Audiotrack, contentDescription = null)
                        Text("مسار الصوت")
                    }
                    DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false }) {
                        audioGroups.forEachIndexed { i, g ->
                            DropdownMenuItem(
                                text = { Text(audioTrackLabel(g, i) + if (g.isSelected) "  ✓" else "") },
                                onClick = {
                                    controller.trackSelectionParameters = controller.trackSelectionParameters.buildUpon()
                                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
                                    audioMenu = false
                                }
                            )
                        }
                    }
                }
            }
            if (videoRatio != null) {
                TextButton(onClick = { fullscreen = true }) {
                    Icon(Icons.Filled.Fullscreen, contentDescription = null)
                    Text("ملء الشاشة")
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
        TextButton(onClick = { ab.tap(controller.currentPosition) }) {
            Text(ab.label() + (ab.a?.let { "  (" + formatTime(it) + (ab.b?.let { e -> " - " + formatTime(e) } ?: "") + ")" } ?: ""))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("تخطي الصمت", Modifier.weight(1f))
            Switch(checked = skipSilence, onCheckedChange = {
                skipSilence = it
                controller.sendCustomCommand(PlayerCommands.skipSilence, PlayerCommands.skipSilenceArgs(it))
            })
        }
        Column {
            TextButton(onClick = { eqMenu = true }) { Text("المعادل: " + EqPresets.names[eqPreset.coerceIn(0, EqPresets.names.size - 1)]) }
            DropdownMenu(expanded = eqMenu, onDismissRequest = { eqMenu = false }) {
                EqPresets.names.forEachIndexed { i, name ->
                    DropdownMenuItem(text = { Text(name + if (i == eqPreset) "  ✓" else "") }, onClick = {
                        eqPreset = i
                        controller.sendCustomCommand(PlayerCommands.equalizer, PlayerCommands.equalizerArgs(i))
                        eqMenu = false
                    })
                }
            }
        }
        if (queue.size > 1) {
            TextButton(onClick = { queueOpen = !queueOpen }) { Text("قائمة التشغيل (" + queue.size + ")" + if (queueOpen) "  ▲" else "  ▼") }
            if (queueOpen) {
                // Reorder: long-press a row and drag it, or use the arrows.
                queue.forEachIndexed { i, name ->
                    Row(
                        Modifier.fillMaxWidth().height(48.dp)
                            .offset { IntOffset(0, if (dragFrom == i) dragDy.toInt() else 0) }
                            .clickable { controller.seekToDefaultPosition(i) }
                            .pointerInput(i, queue.size) {
                                val rowPx = 48.dp.toPx()
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { dragFrom = i; dragDy = 0f },
                                    onDrag = { change, amount -> change.consume(); dragDy += amount.y },
                                    onDragEnd = {
                                        val to = (i + Math.round(dragDy / rowPx)).coerceIn(0, queue.size - 1)
                                        if (to != i) controller.moveMediaItem(i, to)
                                        dragFrom = -1; dragDy = 0f
                                    },
                                    onDragCancel = { dragFrom = -1; dragDy = 0f }
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text((if (i == queueIndex) "▶ " else "") + name, Modifier.weight(1f), maxLines = 1)
                        IconButton(onClick = { controller.moveMediaItem(i, i - 1) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "للأعلى") }
                        IconButton(onClick = { controller.moveMediaItem(i, i + 1) }, enabled = i < queue.size - 1) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "للأسفل") }
                    }
                }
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

/** Picks a readable name for an audio track: its language in Arabic, else the label the file gives, else its number. */
private fun audioTrackLabel(group: Tracks.Group, index: Int): String {
    val f = group.getTrackFormat(0)
    val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }
        ?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale("ar")) }
        ?.takeIf { it.isNotBlank() }
    return lang ?: f.label?.takeIf { it.isNotBlank() } ?: "مسار ${index + 1}"
}

/**
 * The picture. The controller draws into this SurfaceView (ExoPlayer re-attaches cleanly if the view appears after
 * playback started; the old MediaPlayer path lost the picture in that case = black screen).
 * Double-tap the left half = back 10 s, right half = forward 10 s.
 */
@Composable
private fun VideoSurface(
    controller: MediaController,
    ratio: Float,
    cues: List<com.hapiptube.app.player.Cue>,
    positionMs: Long,
    subtitlesOn: Boolean,
    modifier: Modifier,
    onTap: (() -> Unit)? = null,
    gestures: Modifier = Modifier
) {
    val context = LocalContext.current
    val surface = remember { SurfaceView(context) }
    DisposableEffect(surface, controller) {
        controller.setVideoSurfaceView(surface)
        onDispose { controller.clearVideoSurfaceView(surface) }
    }
    Box(modifier) {
        AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize())
        // Transparent layer above the SurfaceView that catches the taps.
        Box(
            Modifier.matchParentSize().pointerInput(controller) {
                detectTapGestures(
                    onTap = { onTap?.invoke() },
                    onDoubleTap = { offset ->
                        val back = offset.x < size.width / 2
                        val target = controller.currentPosition + if (back) -10_000L else 10_000L
                        controller.seekTo(target.coerceAtLeast(0L))
                    }
                )
            }.then(gestures)
        )
        SubtitleOverlay(cues, positionMs, subtitlesOn, Modifier.align(Alignment.BottomCenter))
    }
}

/** Full-screen landscape playback: video fitted on black, controls appear on tap and hide by themselves. */
@Composable
private fun FullscreenPlayer(
    controller: MediaController,
    ratio: Float,
    cues: List<com.hapiptube.app.player.Cue>,
    positionMs: Long,
    subtitlesOn: Boolean,
    isPlaying: Boolean,
    durationMs: Long,
    ab: AbRepeat,
    onSeek: (Long) -> Unit,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    var controls by remember { mutableStateOf(true) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var locked by remember { mutableStateOf(false) }
    var showUnlock by remember { mutableStateOf(false) }
    var crop by remember { mutableStateOf(false) }
    var hud by remember { mutableStateOf<String?>(null) }
    val audioManager = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }

    DisposableEffect(Unit) {
        val activity = context as? android.app.Activity
        val window = activity?.window
        val insets = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }
        activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        insets?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        PipState.setFullscreen(true)
        onDispose {
            // Hand the screen brightness back to the system setting.
            activity?.window?.let { w -> val lp = w.attributes; lp.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; w.attributes = lp }
            PipState.setFullscreen(false)
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            insets?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }
    BackHandler(onBack = { if (locked) showUnlock = true else onExit() })
    LaunchedEffect(hud) { if (hud != null) { delay(900); hud = null } }
    LaunchedEffect(showUnlock) { if (showUnlock) { delay(3000); showUnlock = false } }
    LaunchedEffect(controls, isPlaying, drag) {
        if (controls && isPlaying && drag == null) { delay(3500); controls = false }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Swipe up/down on the left half = brightness, on the right half = volume.
        val volumeLevel = remember { floatArrayOf(0f) }
        val swipe = Modifier.pointerInput(controller) {
            var leftSide = true
            detectVerticalDragGestures(
                onDragStart = { offset ->
                    leftSide = offset.x < size.width / 2
                    volumeLevel[0] = audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat()
                },
                onDragEnd = {},
                onDragCancel = {}
            ) { _, dy ->
                val fraction = -dy / size.height * 1.3f // finger up = positive
                if (leftSide) {
                    val window = (context as? android.app.Activity)?.window
                    if (window != null) {
                        val lp = window.attributes
                        val current = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                        val next = (current + fraction).coerceIn(0.02f, 1f)
                        lp.screenBrightness = next
                        window.attributes = lp
                        hud = "السطوع " + (next * 100).toInt() + "%"
                    }
                } else {
                    val max = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                    volumeLevel[0] = (volumeLevel[0] + fraction * max).coerceIn(0f, max.toFloat())
                    audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, volumeLevel[0].toInt(), 0)
                    hud = "الصوت " + volumeLevel[0].toInt() + " / " + max
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().then(swipe)) {
            // Fit = the whole picture with black bars; crop = the picture fills the screen and its edges are cut off.
            val w = if (crop) maxOf(maxWidth, maxHeight * ratio) else minOf(maxWidth, maxHeight * ratio)
            VideoSurface(
                controller, ratio, cues, positionMs, subtitlesOn,
                Modifier.align(Alignment.Center).requiredSize(w, w / ratio),
                onTap = { controls = !controls }
            )
        }
        hud?.let {
            Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).background(Color(0xAA000000)).padding(horizontal = 16.dp, vertical = 8.dp))
        }
        if (locked) {
            // Touch lock: every touch is swallowed; one tap shows an unlock button for a few seconds.
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { showUnlock = true }) })
            if (showUnlock) {
                IconButton(onClick = { locked = false; showUnlock = false; controls = true }, modifier = Modifier.align(Alignment.Center).background(Color(0xAA000000))) {
                    Icon(Icons.Filled.LockOpen, contentDescription = "فتح القفل", tint = Color.White)
                }
            }
        } else if (controls) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Slider(
                    value = drag ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                    onValueChange = { drag = it },
                    onValueChangeFinished = { drag?.let { f -> onSeek((f * durationMs).toLong()) }; drag = null },
                    enabled = durationMs > 0,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(positionMs) + " / " + formatTime(durationMs), color = Color.White)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { controller.seekToPrevious() }) { Icon(Icons.Filled.SkipPrevious, contentDescription = "السابق", tint = Color.White) }
                        IconButton(onClick = { controller.seekTo((controller.currentPosition - 10_000L).coerceAtLeast(0L)) }) { Icon(Icons.Filled.Replay10, contentDescription = "رجوع 10 ثوانٍ", tint = Color.White) }
                        IconButton(onClick = { if (isPlaying) controller.pause() else controller.play() }) {
                            Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (isPlaying) "إيقاف مؤقت" else "تشغيل", tint = Color.White)
                        }
                        IconButton(onClick = { controller.seekTo(controller.currentPosition + 10_000L) }) { Icon(Icons.Filled.Forward10, contentDescription = "تقديم 10 ثوانٍ", tint = Color.White) }
                        IconButton(onClick = { controller.seekToNext() }) { Icon(Icons.Filled.SkipNext, contentDescription = "التالي", tint = Color.White) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { ab.tap(controller.currentPosition) }) { Text(ab.label(), color = Color.White) }
                        IconButton(onClick = { crop = !crop }) { Icon(Icons.Filled.AspectRatio, contentDescription = if (crop) "عرض كامل الصورة" else "ملء الشاشة بالقص", tint = Color.White) }
                        IconButton(onClick = { locked = true; controls = false }) { Icon(Icons.Filled.Lock, contentDescription = "قفل اللمس", tint = Color.White) }
                        IconButton(onClick = onExit) { Icon(Icons.Filled.FullscreenExit, contentDescription = "خروج من ملء الشاشة", tint = Color.White) }
                    }
                }
            }
        }
    }
}
