package io.github.antocanza.iptvreceiver.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvCatalogNavigationTest {
    @Test fun `channel keys page by visible rows and stop at either end`() {
        assertEquals(9, tvCatalogPage(4, 1, 21, 5, forward = true))
        assertEquals(0, tvCatalogPage(2, 1, 21, 5, forward = false))
        assertEquals(11, tvCatalogPage(2, 3, 21, 11, forward = true))
        assertEquals(19, tvCatalogPage(14, 3, 20, 9, forward = true))
        assertEquals(1, tvCatalogPage(4, 3, 21, 9, forward = false))
    }

    @Test fun `fourth poster remains in the fourth column through a long catalog`() {
        var index = 3
        repeat(11) { row ->
            index = checkNotNull(tvCatalogStep(index, 6, 72, TvCatalogMove.DOWN))
            assertEquals((row + 1) * 6 + 3, index)
        }
        assertEquals(index, tvCatalogStep(index, 6, 72, TvCatalogMove.DOWN))
        repeat(11) { index = checkNotNull(tvCatalogStep(index, 6, 72, TvCatalogMove.UP)) }
        assertEquals(3, index)
        assertNull(tvCatalogStep(index, 6, 72, TvCatalogMove.UP))
    }

    @Test fun `arrows stay inside the row and a short last row has a reachable closest item`() {
        assertEquals(3, tvCatalogStep(3, 3, 8, TvCatalogMove.PREVIOUS))
        assertEquals(5, tvCatalogStep(5, 3, 8, TvCatalogMove.NEXT))
        assertEquals(7, tvCatalogStep(5, 3, 8, TvCatalogMove.DOWN))
        assertEquals(7, tvCatalogStep(7, 3, 8, TvCatalogMove.NEXT))
        assertEquals(6, tvCatalogStep(7, 3, 8, TvCatalogMove.PREVIOUS))
        assertEquals(3, tvCatalogStep(6, 3, 8, TvCatalogMove.UP))
        assertEquals(0, tvCatalogStep(0, 1, 1, TvCatalogMove.DOWN))
    }

    @Test fun `restore tracks identifiers even after reorder and falls back when a title is gone`() {
        val keys = listOf("category:1", "item:1", "item:3", "item:2")
        fun restore(key: String?, index: Int) = tvCatalogRestore(key, index, keys.size, keys::get)
        assertEquals(0, restore(null, 0))
        assertEquals(1, restore("item:1", 1))
        assertEquals(3, restore("item:2", 2))
        assertEquals(2, restore("item:missing", 2))
        assertEquals(3, restore("item:missing", 9))
        assertNull(tvCatalogRestore("item:1", 5, 0, keys::get))
    }
}
