package com.hapiptube.app.player

import android.os.Bundle
import androidx.media3.session.SessionCommand

/** Custom session commands the app sends to its playback service (skip silence, equalizer). */
object PlayerCommands {
    const val ACTION_SKIP_SILENCE = "com.hapiptube.app.SKIP_SILENCE"
    const val ACTION_EQUALIZER = "com.hapiptube.app.EQUALIZER"
    const val KEY_ENABLED = "enabled"
    const val KEY_PRESET = "preset"

    val skipSilence = SessionCommand(ACTION_SKIP_SILENCE, Bundle.EMPTY)
    val equalizer = SessionCommand(ACTION_EQUALIZER, Bundle.EMPTY)

    fun skipSilenceArgs(enabled: Boolean) = Bundle().apply { putBoolean(KEY_ENABLED, enabled) }
    fun equalizerArgs(preset: Int) = Bundle().apply { putInt(KEY_PRESET, preset) }
}

/** Equalizer shapes. The device's own equalizer decides how many bands exist; a preset is a curve spread over them. */
object EqPresets {
    val names = listOf("بدون", "جهير (باس)", "صوت بشري", "حاد")

    /** Gain curve per preset, as a fraction (-1..1) from the lowest band to the highest; scaled to the device's level range. */
    fun curve(preset: Int, band: Int, bands: Int): Float {
        val pos = if (bands <= 1) 0f else band / (bands - 1f)
        return when (preset) {
            1 -> 0.8f * (1f - pos) - 0.2f * pos
            2 -> if (pos in 0.3f..0.7f) 0.6f else -0.1f
            3 -> -0.2f * (1f - pos) + 0.8f * pos
            else -> 0f
        }
    }
}
