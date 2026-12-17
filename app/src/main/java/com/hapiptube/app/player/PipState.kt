package com.hapiptube.app.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.os.Build
import android.util.Rational
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Picture-in-picture bookkeeping (API 26+). The player screen reports whether a video is playing; MainActivity acts on it. */
object PipState {
    private val _inPip = MutableStateFlow(false)
    val inPip: StateFlow<Boolean> = _inPip

    /** True while the full-screen player shows a playing video: leaving the app then shrinks it into a window. */
    @Volatile var eligible: Boolean = false
    @Volatile var aspect: Float = 16f / 9f

    /** True while the player is full-screen landscape: the app frame hides its own back bar. */
    private val _fullscreen = MutableStateFlow(false)
    val fullscreen: StateFlow<Boolean> = _fullscreen
    fun setFullscreen(value: Boolean) { _fullscreen.value = value }

    fun setInPip(value: Boolean) { _inPip.value = value }

    /** @return true when the window was asked to enter PiP. */
    fun enter(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return try {
            // The system only accepts ratios between 1:2.39 and 2.39:1.
            val r = aspect.coerceIn(0.5f, 2.3f)
            val params = PictureInPictureParams.Builder().setAspectRatio(Rational((r * 1000).toInt(), 1000)).build()
            activity.enterPictureInPictureMode(params)
        } catch (e: Exception) {
            false
        }
    }
}
