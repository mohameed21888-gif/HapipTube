package com.hapiptube.app.data.library

/** A named list of library items (by their library id), in the order the user wants them played. */
data class Playlist(val id: Long, val name: String, val itemIds: List<Long>)

/**
 * Pure list operations (unit-tested). Every function returns a NEW list, so the UI state is never mutated in place.
 * Names are trimmed; an empty name is rejected; duplicate names are allowed but the same item is never added twice.
 */
object Playlists {
    const val MAX_NAME = 60

    fun create(all: List<Playlist>, name: String, now: Long): Pair<List<Playlist>, Playlist>? {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isEmpty()) return null
        var id = now
        while (all.any { it.id == id }) id++
        val p = Playlist(id, clean, emptyList())
        return (all + p) to p
    }

    fun rename(all: List<Playlist>, id: Long, name: String): List<Playlist> {
        val clean = name.trim().take(MAX_NAME)
        return if (clean.isEmpty()) all else all.map { if (it.id == id) it.copy(name = clean) else it }
    }

    fun delete(all: List<Playlist>, id: Long): List<Playlist> = all.filter { it.id != id }

    fun add(all: List<Playlist>, id: Long, itemId: Long): List<Playlist> =
        all.map { if (it.id == id && itemId !in it.itemIds) it.copy(itemIds = it.itemIds + itemId) else it }

    fun remove(all: List<Playlist>, id: Long, itemId: Long): List<Playlist> =
        all.map { if (it.id == id) it.copy(itemIds = it.itemIds.filter { x -> x != itemId }) else it }

    /** Moves an item one step earlier ([delta] = -1) or later (+1). Out-of-range moves change nothing. */
    fun move(all: List<Playlist>, id: Long, itemId: Long, delta: Int): List<Playlist> = all.map { p ->
        if (p.id != id) return@map p
        val from = p.itemIds.indexOf(itemId)
        val to = from + delta
        if (from < 0 || to < 0 || to >= p.itemIds.size) p
        else p.copy(itemIds = p.itemIds.toMutableList().also { it.removeAt(from); it.add(to, itemId) })
    }

    /** Drops ids of items that no longer exist in the library (deleted downloads). */
    fun prune(all: List<Playlist>, existing: Set<Long>): List<Playlist> = all.map { p ->
        val kept = p.itemIds.filter { it in existing }
        if (kept.size == p.itemIds.size) p else p.copy(itemIds = kept)
    }
}
