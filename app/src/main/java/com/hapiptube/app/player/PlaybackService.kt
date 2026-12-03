package com.hapiptube.app.player

import android.content.Intent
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

    override fun onCreate() {
        super.onCreate()
        session = MediaSession.Builder(this, HapipPlayer(this)).setCallback(TrustedControllersOnly()).build()
    }

    /**
     * The service must be exported so the system (notification, lock screen, Bluetooth, Assistant) can reach it, but
     * an arbitrary installed app must not be able to connect and queue files into our player (audit, phase 6).
     * media3 marks the system's controllers as "trusted"; our own app connects from the same package.
     */
    private inner class TrustedControllersOnly : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            if (controller.packageName == packageName || controller.isTrusted || session.isMediaNotificationController(controller)) {
                MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
            } else {
                MediaSession.ConnectionResult.reject()
            }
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
