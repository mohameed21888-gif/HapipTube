package com.hapiptube.app.player

import android.content.Context
import android.content.SharedPreferences

/** Small player/library choices kept in SharedPreferences: "stop after the current item" and favourite items. */
object PlayerPrefs {
    private const val PREFS = "player_prefs"
    private fun p(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun stopAfterCurrent(context: Context): Boolean = p(context).getBoolean("stop_after_current", false)
    fun setStopAfterCurrent(context: Context, value: Boolean) { p(context).edit().putBoolean("stop_after_current", value).apply() }

    fun skipSilence(context: Context): Boolean = p(context).getBoolean("skip_silence", false)
    fun setSkipSilence(context: Context, value: Boolean) { p(context).edit().putBoolean("skip_silence", value).apply() }

    /** 0 = equalizer off; see [EqPresets]. */
    fun equalizerPreset(context: Context): Int = p(context).getInt("eq_preset", 0)
    fun setEqualizerPreset(context: Context, value: Int) { p(context).edit().putInt("eq_preset", value).apply() }

    /** Where playback stopped, per library item (resume, Batch 5). Streams and finished items are never stored. */
    fun position(context: Context, id: String): Long = p(context).getLong("pos_$id", 0L)
    fun setPosition(context: Context, id: String, ms: Long) { p(context).edit().putLong("pos_$id", ms).apply() }
    fun clearPosition(context: Context, id: String) { p(context).edit().remove("pos_$id").apply() }

    fun favorites(context: Context): Set<Long> =
        (p(context).getStringSet("favorites", emptySet()) ?: emptySet()).mapNotNull { it.toLongOrNull() }.toSet()

    fun toggleFavorite(context: Context, id: Long): Set<Long> {
        val now = favorites(context).toMutableSet()
        if (!now.add(id)) now.remove(id)
        // getStringSet's result must never be edited in place, so a fresh set is stored.
        p(context).edit().putStringSet("favorites", now.map { it.toString() }.toSet()).apply()
        return now
    }
}
