package com.hapiptube.app.player

import android.content.Context
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Looper
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * D-011: the app's player. A lightweight media3 `Player` (SimpleBasePlayer, an officially documented
 * extension point) that drives Android's built-in [MediaPlayer], instead of shipping the whole ExoPlayer
 * engine. It only ever plays local files that were already downloaded (no DASH/HLS/DRM), which is exactly
 * what MediaPlayer is good at. media3-session sits on top of this and provides the notification, lock screen
 * and headset-button integration, the same as it would for ExoPlayer.
 *
 * All methods run on the main thread (the Looper passed to SimpleBasePlayer), as MediaPlayer requires.
 *
 * Known gaps (recorded in TRACKING): no Shuffle mode flag (the UI shuffles the
 * list before handing it over), no queue move/reorder, no PiP/Cast.
 */
@UnstableApi
class HapipPlayer(private val context: Context) : SimpleBasePlayer(Looper.getMainLooper()) {

    private var items: List<MediaItem> = emptyList()
    private var currentIndex = 0

    private var mediaPlayer: MediaPlayer? = null
    private var prepared = false
    private var preparing = false
    private var ended = false
    /** True after stop()/release until the next prepare: the item list is kept but nothing is loaded (STATE_IDLE). */
    private var stopped = false
    private var error: PlaybackException? = null

    private var playWhenReady = false
    private var repeatMode = Player.REPEAT_MODE_OFF
    private var speed = 1f
    private var durationMs = C.TIME_UNSET
    private var startPositionMs = 0L
    private var videoSize = VideoSize.UNKNOWN
    private var surface: Surface? = null

    // ---- headphones unplugged / Bluetooth dropped: pause instead of blasting the speaker ----
    private val noisyReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, intent: android.content.Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && playWhenReady) {
                resumeOnFocusGain = false
                updatePlayWhenReady(false)
            }
        }
    }
    private var noisyRegistered = false
    private fun registerNoisy() {
        if (noisyRegistered) return
        context.applicationContext.registerReceiver(noisyReceiver, android.content.IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        noisyRegistered = true
    }
    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        try { context.applicationContext.unregisterReceiver(noisyReceiver) } catch (e: Exception) { /* already gone */ }
        noisyRegistered = false
    }

    // ---- audio focus ----
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var resumeOnFocusGain = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // Another app took over for good (e.g. a music app): stop and don't auto-resume.
                resumeOnFocusGain = false
                updatePlayWhenReady(false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // A call/navigation prompt: pause now, continue when it ends.
                resumeOnFocusGain = playWhenReady
                updatePlayWhenReady(false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mediaPlayer?.setVolume(0.2f, 0.2f)
            AudioManager.AUDIOFOCUS_GAIN -> {
                mediaPlayer?.setVolume(1f, 1f)
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    updatePlayWhenReady(true)
                }
            }
        }
    }

    // ------------------------------------------------------------------ State

    override fun getState(): SimpleBasePlayer.State {
        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_SET_REPEAT_MODE,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA, Player.COMMAND_SET_MEDIA_ITEM,
                Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_VIDEO_SURFACE,
                Player.COMMAND_RELEASE
            )
            .build()

        val playlist = items.mapIndexed { index, item ->
            SimpleBasePlayer.MediaItemData.Builder(/* uid= */ "${item.mediaId}#$index")
                .setMediaItem(item)
                .setMediaMetadata(item.mediaMetadata)
                .setDurationUs(
                    if (index == currentIndex && durationMs != C.TIME_UNSET) durationMs * 1000 else C.TIME_UNSET
                )
                .setIsSeekable(true)
                .build()
        }

        val playbackState = when {
            items.isEmpty() || error != null || stopped -> Player.STATE_IDLE
            ended -> Player.STATE_ENDED
            preparing || !prepared -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }

        val builder = SimpleBasePlayer.State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setPlayerError(error)
            .setRepeatMode(repeatMode)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setVideoSize(videoSize)
            .setPlaylist(playlist)
        if (items.isNotEmpty()) {
            builder.setCurrentMediaItemIndex(currentIndex)
            builder.setContentPositionMs(currentPositionMs())
        }
        return builder.build()
    }

    private fun currentPositionMs(): Long {
        if (ended && durationMs != C.TIME_UNSET) return durationMs
        val player = mediaPlayer
        return if (player != null && prepared) player.currentPosition.toLong() else startPositionMs
    }

    // ---------------------------------------------------------------- Handlers

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        updatePlayWhenReady(playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        if (items.isNotEmpty() && mediaPlayer == null) loadIndex(currentIndex, startPositionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        releaseMediaPlayer()
        abandonFocus()
        playWhenReady = false
        ended = false
        stopped = true
        startPositionMs = 0
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        unregisterNoisy()
        releaseMediaPlayer()
        abandonFocus()
        items = emptyList()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        this.repeatMode = repeatMode
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        speed = playbackParameters.speed
        applySpeedIfPlaying()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long
    ): ListenableFuture<*> {
        items = mediaItems
        currentIndex = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, (mediaItems.size - 1).coerceAtLeast(0))
        val position = if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs
        if (items.isEmpty()) {
            releaseMediaPlayer()
        } else {
            loadIndex(currentIndex, position)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        val insertAt = index.coerceIn(0, items.size)
        val wasEmpty = items.isEmpty()
        items = items.toMutableList().apply { addAll(insertAt, mediaItems) }
        if (wasEmpty) {
            currentIndex = 0
            loadIndex(0, 0)
        } else if (insertAt <= currentIndex) {
            currentIndex += mediaItems.size // keep pointing at the same item that is playing
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val end = toIndex.coerceAtMost(items.size)
        val removingCurrent = currentIndex in fromIndex until end
        items = items.toMutableList().apply { subList(fromIndex, end).clear() }
        when {
            items.isEmpty() -> { releaseMediaPlayer(); currentIndex = 0 }
            removingCurrent -> loadIndex(fromIndex.coerceAtMost(items.size - 1).also { currentIndex = it }, 0)
            fromIndex < currentIndex -> currentIndex -= (end - fromIndex)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (mediaItemIndex == C.INDEX_UNSET || items.isEmpty()) return Futures.immediateVoidFuture()
        val target = if (positionMs == C.TIME_UNSET) 0L else positionMs
        if (mediaItemIndex != currentIndex || mediaPlayer == null || ended) {
            currentIndex = mediaItemIndex.coerceIn(0, items.size - 1)
            loadIndex(currentIndex, target)
        } else {
            seekInCurrent(target)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
        if (videoOutput is Surface) {
            surface = videoOutput
            mediaPlayer?.setSurface(videoOutput)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
        surface = null
        mediaPlayer?.setSurface(null)
        return Futures.immediateVoidFuture()
    }

    // ------------------------------------------------------------ MediaPlayer

    /** Replaces the underlying MediaPlayer with one for item [index], starting at [positionMs]. */
    private fun loadIndex(index: Int, positionMs: Long) {
        releaseMediaPlayer()
        error = null
        ended = false
        stopped = false
        startPositionMs = positionMs
        durationMs = C.TIME_UNSET
        videoSize = VideoSize.UNKNOWN
        currentIndex = index

        val uri = items[index].localConfiguration?.uri
        if (uri == null) {
            failWith("عنصر التشغيل بلا مسار ملف", null, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
            return
        }

        val player = MediaPlayer()
        mediaPlayer = player
        preparing = true
        prepared = false
        try {
            player.setAudioAttributes(
                PlatformAudioAttributes.Builder()
                    .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                    .setContentType(PlatformAudioAttributes.CONTENT_TYPE_UNKNOWN)
                    .build()
            )
            if (uri.scheme == "http" || uri.scheme == "https") {
                // A web stream: send the headers the source asked for (User-Agent, Referer...).
                val headers = HashMap<String, String>()
                items[index].mediaMetadata.extras?.let { b ->
                    for (key in b.keySet()) if (key.startsWith("hdr_")) b.getString(key)?.let { headers[key.removePrefix("hdr_")] = it }
                }
                player.setDataSource(context, uri, headers)
            } else {
                player.setDataSource(context, uri)
            }
            surface?.let { player.setSurface(it) }
            player.setOnPreparedListener { onPrepared(it) }
            player.setOnCompletionListener { onCompleted() }
            player.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoSize = VideoSize(w, h)
                    invalidateState()
                }
            }
            player.setOnErrorListener { _, what, extra ->
                failWith("تعذّر تشغيل الملف (كود $what/$extra)", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            failWith("تعذّر فتح الملف", e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
    }

    private fun onPrepared(player: MediaPlayer) {
        if (player !== mediaPlayer) return // a stale callback from a player we already replaced
        prepared = true
        preparing = false
        durationMs = player.duration.toLong().takeIf { it > 0 } ?: C.TIME_UNSET
        if (startPositionMs > 0) seekPlatform(player, startPositionMs)
        if (playWhenReady) {
            if (requestFocus()) {
                player.start()
                applySpeedIfPlaying()
            } else {
                playWhenReady = false // another app holds focus (e.g. a call): stay paused rather than "playing" silently
            }
        }
        invalidateState()
    }

    private fun onCompleted() {
        val last = currentIndex >= items.size - 1
        when {
            // "Don't continue" (D-016 item 14): finish this item, then wait. The next item is loaded but paused.
            com.hapiptube.app.player.PlayerPrefs.stopAfterCurrent(context) -> {
                abandonFocus()
                if (!last) { playWhenReady = false; loadIndex(currentIndex + 1, 0) } else { ended = true; playWhenReady = false }
            }
            repeatMode == Player.REPEAT_MODE_ONE -> loadIndex(currentIndex, 0)
            !last -> loadIndex(currentIndex + 1, 0)
            repeatMode == Player.REPEAT_MODE_ALL -> loadIndex(0, 0)
            else -> {
                ended = true
                playWhenReady = false
                abandonFocus()
            }
        }
        invalidateState()
    }

    private fun updatePlayWhenReady(value: Boolean) {
        if (value) registerNoisy()
        playWhenReady = value
        val player = mediaPlayer
        if (value) {
            if (prepared && player != null && !player.isPlaying) {
                if (ended) { loadIndex(currentIndex, 0) } else if (requestFocus()) {
                    player.start()
                    applySpeedIfPlaying()
                }
            }
        } else if (player != null && prepared && player.isPlaying) {
            player.pause()
        }
        invalidateState()
    }

    /**
     * Setting playbackParams on a PAUSED MediaPlayer starts playback on some API levels (23 included), so the
     * speed is only ever applied right after start(); a speed picked while paused is applied on the next start.
     */
    private fun applySpeedIfPlaying() {
        val player = mediaPlayer ?: return
        if (!prepared || !player.isPlaying) return
        try {
            player.playbackParams = player.playbackParams.setSpeed(speed)
        } catch (e: IllegalArgumentException) {
            speed = 1f // the decoder refused this rate; fall back instead of crashing
        }
    }

    private fun seekInCurrent(positionMs: Long) {
        val player = mediaPlayer ?: return
        if (!prepared) { startPositionMs = positionMs; return }
        ended = false
        seekPlatform(player, positionMs)
    }

    private fun seekPlatform(player: MediaPlayer, positionMs: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            player.seekTo(positionMs, MediaPlayer.SEEK_CLOSEST)
        } else {
            player.seekTo(positionMs.toInt())
        }
    }

    private fun failWith(message: String, cause: Throwable?, code: Int) {
        error = PlaybackException(message, cause, code)
        preparing = false
        prepared = false
        playWhenReady = false
        releaseMediaPlayer(keepError = true)
        invalidateState()
    }

    private fun releaseMediaPlayer(keepError: Boolean = false) {
        mediaPlayer?.let {
            it.setOnPreparedListener(null)
            it.setOnCompletionListener(null)
            it.setOnErrorListener(null)
            it.setOnVideoSizeChangedListener(null)
            runCatching { it.release() }
        }
        mediaPlayer = null
        prepared = false
        preparing = false
        if (!keepError) error = null
    }

    // ------------------------------------------------------------ Audio focus

    private fun requestFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    PlatformAudioAttributes.Builder()
                        .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                        .setContentType(PlatformAudioAttributes.CONTENT_TYPE_UNKNOWN)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
                .also { focusRequest = it }
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }
}
