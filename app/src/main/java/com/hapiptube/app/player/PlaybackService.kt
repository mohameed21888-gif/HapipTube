package com.hapiptube.app.player

import android.content.Intent
import android.os.Bundle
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

/**
 * Hosts the player in a foreground "media playback" service so audio keeps playing with the app closed, with the
 * system notification / lock-screen controls / headset buttons supplied by media3-session (D-011).
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    private val closeCommand = SessionCommand(ACTION_CLOSE, Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        // A red-cross style button in the notification: stops playback and removes the notification (a playing media
        // notification cannot be swiped away on Android, so the app offers its own close button).
        val closeButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName("إغلاق")
            .setCustomIconResId(R.drawable.ic_notif_close)
            .setSessionCommand(closeCommand)
            .build()
        session = MediaSession.Builder(this, HapipPlayer(this))
            .setCallback(TrustedControllersOnly())
            .setCustomLayout(ImmutableList.of(closeButton))
            .build()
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
                        MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(closeCommand).build()
                    )
                    .build()
            } else {
                MediaSession.ConnectionResult.reject()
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
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
