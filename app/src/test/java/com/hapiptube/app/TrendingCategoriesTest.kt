package com.hapiptube.app

import com.hapiptube.app.data.download.TrendingCategories
import org.junit.Assert.assertEquals
import org.junit.Test

class TrendingCategoriesTest {
    @Test fun nothingPickedMeansGeneral() {
        assertEquals(listOf("general"), TrendingCategories.toFetch(emptySet()).map { it.id })
    }

    @Test fun pickedCategoriesKeepDisplayOrderAndIgnoreUnknown() {
        val ids = TrendingCategories.toFetch(setOf("music", "zzz", "news")).map { it.id }
        assertEquals(listOf("news", "music"), ids)
    }

    @Test fun interleaveMixesAndDropsDuplicates() {
        val a = listOf("a1", "a2", "x")
        val b = listOf("b1", "x", "b3", "b4")
        assertEquals(listOf("a1", "b1", "a2", "x", "b3", "b4"), TrendingCategories.interleave(listOf(a, b)) { it })
    }

    @Test fun interleaveOfNothingIsEmpty() {
        assertEquals(emptyList<String>(), TrendingCategories.interleave(emptyList<List<String>>()) { it })
    }
}
