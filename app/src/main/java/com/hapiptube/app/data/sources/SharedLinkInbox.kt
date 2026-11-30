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
