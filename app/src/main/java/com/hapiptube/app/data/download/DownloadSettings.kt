package com.hapiptube.app.data.download

import android.content.Context
import android.net.Uri

/**
 * Where finished files go (D-016 item 12). Default: Movies/HapipTube and Music/HapipTube. The user may pick a custom
 * folder separately for video and audio (Storage Access Framework tree URI, persisted permission). The settings
 * screen that edits these values comes with the settings phase; the download engine already honours them.
 */
object DownloadSettings {
    private const val PREFS = "download_settings"
    private const val KEY_VIDEO_TREE = "video_tree_uri"
    private const val KEY_AUDIO_TREE = "audio_tree_uri"

    fun treeUri(context: Context, isAudio: Boolean): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(if (isAudio) KEY_AUDIO_TREE else KEY_VIDEO_TREE, null)
            ?.let { Uri.parse(it) }

    /** Pass null to go back to the default folder. The caller must already hold a persisted URI permission for [uri]. */
    fun setTreeUri(context: Context, isAudio: Boolean, uri: Uri?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .apply { if (uri == null) remove(if (isAudio) KEY_AUDIO_TREE else KEY_VIDEO_TREE) else putString(if (isAudio) KEY_AUDIO_TREE else KEY_VIDEO_TREE, uri.toString()) }
            .apply()
    }

    private const val KEY_WIFI_ONLY = "wifi_only"

    /** D-016: when true, downloads wait for an unmetered network (Wi-Fi) instead of using mobile data. Default off. */
    fun wifiOnly(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WIFI_ONLY, false)

    fun setWifiOnly(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WIFI_ONLY, value).apply()
    }
}
