package com.hapiptube.app.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.hapiptube.app.data.local.DownloadTaskEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The UI's handle on playback: connects to [PlaybackService] and exposes the resulting MediaController.
 * One connection for the whole process (the service owns the real player; this is just a remote control).
 */
class PlayerConnection private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val _controller = MutableStateFlow<MediaController?>(null)

    /** Null until the service has connected (a few hundred ms after first use). */
    val controller: StateFlow<MediaController?> = _controller

    private var connecting = false
    /** A play request made before the connection finished; applied as soon as it does (taps are never lost). */
    private var pending: Pair<List<MediaItem>, Int>? = null

    init { connect() }

    /** Main thread only. Safe to call repeatedly: a failed attempt is retried by the next [play]. */
    private fun connect() {
        if (connecting || _controller.value != null) return
        connecting = true
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        future.addListener(
            {
                connecting = false
                val connected = try { future.get() } catch (e: Exception) { null }
                _controller.value = connected
                val request = pending
                pending = null
                if (connected != null && request != null) start(connected, request.first, request.second)
            },
            ContextCompat.getMainExecutor(appContext)
        )
    }

    private fun start(controller: MediaController, items: List<MediaItem>, startIndex: Int) {
        val index = startIndex.coerceIn(0, items.size - 1)
        // Continue from where this item stopped last time (library files only).
        val resumeAt = items[index].mediaId.takeIf { it.toLongOrNull() != null }?.let { PlayerPrefs.position(appContext, it) } ?: 0L
        controller.setMediaItems(items, index, resumeAt)
        controller.prepare()
        controller.play()
    }

    /** Plays [tasks] (completed downloads) in the given order, starting at [startIndex]. */
    fun play(tasks: List<DownloadTaskEntity>, startIndex: Int) {
        // startIndex indexes [tasks]; rows that cannot become a MediaItem are dropped, so re-map it.
        val wanted = tasks.getOrNull(startIndex)
        val items = tasks.mapNotNull { toMediaItem(it) }
        if (items.isEmpty()) return
        val index = items.indexOfFirst { it.mediaId == wanted?.id?.toString() }.coerceAtLeast(0)
        val controller = _controller.value
        if (controller != null) {
            start(controller, items, index)
        } else {
            pending = items to index
            connect() // retries if the first attempt failed
        }
    }

    /** Plays a web stream directly (no download). Request headers travel in the item's metadata extras ("hdr_<Name>"). */
    fun playStream(title: String, thumbnailUrl: String?, option: com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption) {
        val extras = android.os.Bundle().apply { option.requestHeaders().forEach { (k, v) -> putString("hdr_$k", v) } }
        val item = MediaItem.Builder()
            .setMediaId("stream:" + option.streamUrl.hashCode())
            .setUri(option.streamUrl)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .apply { if (!thumbnailUrl.isNullOrBlank()) setArtworkUri(Uri.parse(thumbnailUrl)) }
                    .setExtras(extras)
                    .build()
            )
            .build()
        val controller = _controller.value
        if (controller != null) {
            start(controller, listOf(item), 0)
        } else {
            pending = listOf(item) to 0
            connect()
        }
    }

    /** Plays a file opened from another app ("Open with"). */
    fun playUri(uri: Uri, title: String?) {
        val item = MediaItem.Builder()
            .setMediaId("ext:" + uri.hashCode())
            .setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title ?: "HapipTube").build())
            .build()
        val controller = _controller.value
        if (controller != null) {
            start(controller, listOf(item), 0)
        } else {
            pending = listOf(item) to 0
            connect()
        }
    }

    private fun toMediaItem(task: DownloadTaskEntity): MediaItem? {
        val location = task.destinationUri ?: return null
        // Published files are content:// URIs (Android 10+); older devices keep a plain file path.
        val uri = if (location.startsWith("content:")) Uri.parse(location) else Uri.fromFile(File(location))
        return MediaItem.Builder()
            .setMediaId(task.id.toString())
            .setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(task.title ?: "HapipTube").build())
            .build()
    }

    companion object {
        @Volatile private var INSTANCE: PlayerConnection? = null

        fun getInstance(context: Context): PlayerConnection =
            INSTANCE ?: synchronized(this) { INSTANCE ?: PlayerConnection(context).also { INSTANCE = it } }
    }
}
