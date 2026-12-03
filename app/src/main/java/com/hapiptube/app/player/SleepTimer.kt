package com.hapiptube.app.player

import android.os.Handler
import android.os.Looper
import androidx.media3.session.MediaController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Sleep timer (D-016 item 14): pauses playback after N minutes, or when the current item ends. It lives in the app
 * process next to the playback service, so it keeps working with the screen off and the app in the background.
 */
object SleepTimer {
    private val handler = Handler(Looper.getMainLooper())
    private val _endsAtMillis = MutableStateFlow<Long?>(null)
    private var task: Runnable? = null

    /** Wall-clock time (System.currentTimeMillis) when playback will pause, or null when no timer runs. */
    val endsAtMillis: StateFlow<Long?> = _endsAtMillis

    fun start(controller: MediaController, minutes: Int) {
        cancel()
        val run = Runnable {
            controller.pause()
            task = null
            _endsAtMillis.value = null
        }
        task = run
        _endsAtMillis.value = System.currentTimeMillis() + minutes * 60_000L
        handler.postDelayed(run, minutes * 60_000L)
    }

    fun cancel() {
        task?.let { handler.removeCallbacks(it) }
        task = null
        _endsAtMillis.value = null
    }
}
