package com.hapiptube.app.data.sources

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Hand-off point between MainActivity (which receives Share / "Open with" intents) and the Compose UI.
 * A link arriving here only PRE-FILLS the downloads field: nothing is downloaded until the user picks video or MP3.
 */
object SharedLinkInbox {
    private val _link = MutableStateFlow<String?>(null)
    val link: StateFlow<String?> = _link

    fun offer(url: String) { _link.value = url }
    fun consume() { _link.value = null }
}

/** "Open the downloads tab" requests from a download notification (MainActivity -> AppShell). */
object OpenDownloadsInbox {
    private val _requested = MutableStateFlow(false)
    val requested: StateFlow<Boolean> = _requested

    fun request() { _requested.value = true }
    fun consume() { _requested.value = false }
}

/** "Open the full player" requests: tap on the playback notification, or a media file opened from another app. */
object OpenPlayerInbox {
    const val ACTION = "com.hapiptube.app.OPEN_PLAYER"
    private val _requested = MutableStateFlow(false)
    val requested: StateFlow<Boolean> = _requested

    fun request() { _requested.value = true }
    fun consume() { _requested.value = false }
}

/**
 * A link found on the clipboard when HapipTube came to the front (D-016 item 9). Android 10+ forbids reading the
 * clipboard from the background, so this is only ever filled from MainActivity while the app has window focus.
 * The home tab shows it as a dismissible suggestion; nothing is downloaded without a tap.
 */
object ClipboardLinkInbox {
    private val _link = MutableStateFlow<String?>(null)
    val link: StateFlow<String?> = _link
    private var lastSeen: String? = null

    /** Offers [url] unless it is the one the user already saw (or dismissed). */
    fun offer(url: String) {
        if (url == lastSeen) return
        lastSeen = url
        _link.value = url
    }

    fun dismiss() { _link.value = null }
}
