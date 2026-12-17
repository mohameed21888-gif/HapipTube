package com.hapiptube.app.player

import java.util.concurrent.ConcurrentHashMap

/**
 * Request headers (cookies, referer, user agent) for streams played straight from a web link. The controller sends them as
 * "hdr_<Name>" entries in the item's metadata extras; [PlaybackService] registers them here by URL and the player's data source
 * adds them to the matching requests.
 */
object StreamHeaders {
    private val byUrl = ConcurrentHashMap<String, Map<String, String>>()

    fun register(url: String, headers: Map<String, String>) {
        if (headers.isEmpty()) return
        if (byUrl.size > 50) byUrl.clear() // tiny cache: only the few most recent streams matter
        byUrl[url] = headers
    }

    fun forUrl(url: String): Map<String, String>? = byUrl[url]

    /** Pulls the "hdr_" entries out of an item's extras. */
    fun fromExtras(extras: android.os.Bundle?): Map<String, String> {
        if (extras == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (key in extras.keySet()) if (key.startsWith("hdr_")) extras.getString(key)?.let { out[key.removePrefix("hdr_")] = it }
        return out
    }
}
