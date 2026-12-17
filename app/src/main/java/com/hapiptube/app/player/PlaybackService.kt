package com.hapiptube.app.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.hapiptube.app.MainActivity
import com.hapiptube.app.data.sources.OpenPlayerInbox
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.hapiptube.app.R
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import android.media.audiofx.Equalizer

/**
 * Hosts the ExoPlayer in a foreground "media playback" service so audio keeps playing with the app closed, with the
 * system notification / lock-screen controls / headset buttons supplied by media3-session (D-035, replaces D-011's MediaPlayer).
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    private val closeCommand = SessionCommand(ACTION_CLOSE, Bundle.EMPTY)
    private val handler = Handler(Looper.getMainLooper())
    private var exo: ExoPlayer? = null
    private var equalizer: Equalizer? = null

    /** (Re)creates the equalizer on the player's audio session and applies the saved preset. Devices without one just skip it. */
    private fun applyEqualizer(sessionId: Int, preset: Int) {
        try {
            if (equalizer == null || sessionId != lastEqSession) {
                equalizer?.release()
                equalizer = if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) Equalizer(0, sessionId) else null
                lastEqSession = sessionId
            }
            val eq = equalizer ?: return
            eq.enabled = preset != 0
            val range = eq.bandLevelRange // [min, max] in millibels
            val bands = eq.numberOfBands.toInt()
            for (b in 0 until bands) {
                val level = (EqPresets.curve(preset, b, bands) * range[1]).toInt().coerceIn(range[0].toInt(), range[1].toInt())
                eq.setBandLevel(b.toShort(), level.toShort())
            }
        } catch (ignored: Exception) {
            // no equalizer on this device or session: playback is unaffected
        }
    }
    private var lastEqSession = -1

    /** Remembers where a library item stopped (resume). Streams, external files and (nearly) finished items are not kept. */
    private fun savePosition(item: MediaItem?, positionMs: Long, durationMs: Long) {
        val id = item?.mediaId?.takeIf { it.toLongOrNull() != null } ?: return
        val finished = durationMs != C.TIME_UNSET && durationMs > 0 && positionMs > durationMs - 10_000L
        if (positionMs < 5_000L || finished) PlayerPrefs.clearPosition(this, id) else PlayerPrefs.setPosition(this, id, positionMs)
    }

    private val periodicSave = object : Runnable {
        override fun run() {
            exo?.let { if (it.isPlaying) savePosition(it.currentMediaItem, it.currentPosition, it.duration) }
            handler.postDelayed(this, 10_000L)
        }
    }

    private fun buildPlayer(): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        // Streams played from a web link need the site's headers (cookies / referer): added per URL from the registry.
        val withHeaders = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, http)) { spec ->
            StreamHeaders.forUrl(spec.uri.toString())?.let { spec.withAdditionalHeaders(it) } ?: spec
        }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(withHeaders))
            // Audio focus (calls, other players) and headphone-unplug pause are handled by ExoPlayer itself.
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // "Don't continue after this item" (D-016 item 14): the next item is loaded but paused.
                if ((reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) &&
                    PlayerPrefs.stopAfterCurrent(this@PlaybackService)
                ) player.pause()
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                // Moving to another item: the previous one stopped at old.positionMs.
                // A finished item must not resume at its very end: forget it. A skipped one keeps its place.
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    old.mediaItem?.mediaId?.takeIf { it.toLongOrNull() != null }?.let { PlayerPrefs.clearPosition(this@PlaybackService, it) }
                } else if (reason == Player.DISCONTINUITY_REASON_SKIP) {
                    savePosition(old.mediaItem, old.positionMs, C.TIME_UNSET)
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyEqualizer(audioSessionId, PlayerPrefs.equalizerPreset(this@PlaybackService))
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) savePosition(player.currentMediaItem, player.currentPosition, player.duration)
            }
        })
        player.skipSilenceEnabled = PlayerPrefs.skipSilence(this)
        applyEqualizer(player.audioSessionId, PlayerPrefs.equalizerPreset(this))
        return player
    }

    override fun onCreate() {
        super.onCreate()
        // A red-cross style button in the notification: stops playback and removes the notification (a playing media
        // notification cannot be swiped away on Android, so the app offers its own close button).
        val closeButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName("إغلاق")
            .setCustomIconResId(R.drawable.ic_notif_close)
            .setSessionCommand(closeCommand)
            .build()
        val player = buildPlayer().also { exo = it }
        // Tapping the notification / lock-screen card opens the app's full player.
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).setAction(OpenPlayerInbox.ACTION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        session = MediaSession.Builder(this, player)
            .setCallback(TrustedControllersOnly())
            .setCustomLayout(ImmutableList.of(closeButton))
            .setSessionActivity(open)
            .build()
        handler.postDelayed(periodicSave, 10_000L)
    }

    /**
     * The service must be exported so the system (notification, lock screen, Bluetooth, Assistant) can reach it, but
     * an arbitrary installed app must not be able to connect and queue files into our player (audit, phase 6).
     * media3 marks the system's controllers as "trusted"; our own app connects from the same package.
     */
    private inner class TrustedControllersOnly : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            if (controller.packageName == packageName || controller.isTrusted || session.isMediaNotificationController(controller)) {
                MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(
                        MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(closeCommand).add(PlayerCommands.skipSilence).add(PlayerCommands.equalizer).build()
                    )
                    .build()
            } else {
                MediaSession.ConnectionResult.reject()
            }

        /** The app queues items by URL; web streams bring their request headers, which are registered for the data source. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> {
            mediaItems.forEach { item ->
                val uri = item.localConfiguration?.uri?.toString() ?: return@forEach
                StreamHeaders.register(uri, StreamHeaders.fromExtras(item.mediaMetadata.extras))
            }
            return Futures.immediateFuture(mediaItems)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_CLOSE) {
                session.player.run {
                    pause()
                    stop()
                    clearMediaItems()
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == PlayerCommands.ACTION_SKIP_SILENCE) {
                val on = args.getBoolean(PlayerCommands.KEY_ENABLED, false)
                PlayerPrefs.setSkipSilence(this@PlaybackService, on)
                exo?.skipSilenceEnabled = on
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == PlayerCommands.ACTION_EQUALIZER) {
                val preset = args.getInt(PlayerCommands.KEY_PRESET, 0).coerceIn(0, EqPresets.names.size - 1)
                PlayerPrefs.setEqualizerPreset(this@PlaybackService, preset)
                exo?.let { applyEqualizer(it.audioSessionId, preset) }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    private companion object {
        const val ACTION_CLOSE = "com.hapiptube.app.CLOSE_PLAYBACK"
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    // Swiping the app away should end the service unless something is actively playing.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(periodicSave)
        exo?.let { savePosition(it.currentMediaItem, it.currentPosition, it.duration) }
        equalizer?.release()
        equalizer = null
        exo = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
