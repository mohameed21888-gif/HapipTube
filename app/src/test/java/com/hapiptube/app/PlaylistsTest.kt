package com.hapiptube.app

import com.hapiptube.app.data.library.Playlists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistsTest {
    @Test fun createRejectsEmptyNameAndTrims() {
        assertNull(Playlists.create(emptyList(), "   ", 1L))
        val (list, p) = Playlists.create(emptyList(), "  مفضلتي  ", 5L)!!
        assertEquals("مفضلتي", p.name)
        assertEquals(1, list.size)
    }

    @Test fun createKeepsIdsUnique() {
        val (a, p1) = Playlists.create(emptyList(), "أ", 7L)!!
        val (_, p2) = Playlists.create(a, "ب", 7L)!!
        assertEquals(7L, p1.id)
        assertEquals(8L, p2.id)
    }

    @Test fun sameItemIsNeverAddedTwice() {
        val (a, p) = Playlists.create(emptyList(), "x", 1L)!!
        val once = Playlists.add(a, p.id, 10L)
        val twice = Playlists.add(once, p.id, 10L)
        assertEquals(listOf(10L), twice.single().itemIds)
    }

    @Test fun moveStaysInsideBounds() {
        val (a, p) = Playlists.create(emptyList(), "x", 1L)!!
        val full = listOf(1L, 2L, 3L).fold(a) { acc, id -> Playlists.add(acc, p.id, id) }
        assertEquals(listOf(2L, 1L, 3L), Playlists.move(full, p.id, 1L, +1).single().itemIds)
        assertEquals(listOf(1L, 2L, 3L), Playlists.move(full, p.id, 1L, -1).single().itemIds)
        assertEquals(listOf(1L, 2L, 3L), Playlists.move(full, p.id, 3L, +1).single().itemIds)
    }

    @Test fun pruneDropsMissingLibraryItemsOnly() {
        val (a, p) = Playlists.create(emptyList(), "x", 1L)!!
        val full = listOf(1L, 2L, 3L).fold(a) { acc, id -> Playlists.add(acc, p.id, id) }
        assertEquals(listOf(1L, 3L), Playlists.prune(full, setOf(1L, 3L)).single().itemIds)
    }
}
