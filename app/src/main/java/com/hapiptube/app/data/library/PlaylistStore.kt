package com.hapiptube.app.data.library

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Keeps playlists in one small JSON file inside the app's private folder (no database change, no cloud). */
class PlaylistStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "playlists.json")

    fun load(): List<Playlist> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val ids = o.getJSONArray("items")
                Playlist(o.getLong("id"), o.getString("name"), (0 until ids.length()).map { ids.getLong(it) })
            }
        } catch (e: Exception) {
            emptyList() // a damaged file must not crash the library; the lists simply start empty
        }
    }

    fun save(all: List<Playlist>) {
        val arr = JSONArray()
        all.forEach { p ->
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("items", JSONArray().also { a -> p.itemIds.forEach { a.put(it) } }))
        }
        // Write to a temp file first so a crash mid-write cannot lose the existing lists.
        val tmp = File(file.parentFile, "playlists.json.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}
