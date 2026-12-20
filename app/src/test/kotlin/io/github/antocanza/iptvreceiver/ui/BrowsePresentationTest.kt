package io.github.antocanza.iptvreceiver.ui

import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentMetadata
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Programme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class BrowsePresentationTest {
    @Test fun `all five ranks keep provider order even for metadata and punctuation matches`() {
        val titles = listOf("Trip", "A solar day", "My—Sol", "Solar", " Sol ", "One", "Sol", "Solstice", "A:Sol", "Insoluble")
        val items = titles.mapIndexed { index, title ->
            CatalogItem(index.toString(), title, ContentType.SERIES, metadata = ContentMetadata(genres = listOf("Sol")))
        }
        val query = " sOL "
        assertEquals(listOf(4, 3, 2, 1, 0, 4, 0, 1, 2, 3), items.map { searchRank(it.title, query) })
        assertEquals(listOf("4", "6", "3", "7", "2", "8", "1", "9", "0", "5"),
            sortCatalog(items, CatalogSort.RELEVANCE, query).map { it.id })
        assertEquals(items, sortCatalog(items, CatalogSort.RELEVANCE, "   "))
        assertEquals(titles, items.map { it.title })
    }

    @Test fun `schedule groups local days without rewriting archive clocks or losing repeated titles`() {
        val midnight = Instant.parse("2026-03-21T05:00:00Z").epochSecond
        val zone = ZoneOffset.ofHours(-5)
        val today = LocalDate.of(2026, 3, 21)
        val now = midnight + 1800
        val programmes = (0..3).map { index ->
            val start = midnight + (index - 2) * 1800L
            Programme(index.toString(), if (index == 1) "Sport" else "News", "", start, start + 1800, true, "provider-clock")
        }
        val past = guideDays(programmes, true, now, " nEWs ", zone)
        assertEquals(listOf(today, today.minusDays(1)), past.keys.toList())
        assertSame(programmes[2], past.getValue(today).single())
        assertSame(programmes[0], past.getValue(today.minusDays(1)).single())
        assertEquals(listOf(programmes[1], programmes[0]), guideDays(programmes, true, now, "", zone).getValue(today.minusDays(1)))
        assertEquals(mapOf(today to listOf(programmes[3])), guideDays(programmes, false, now, "", zone))
    }
}
