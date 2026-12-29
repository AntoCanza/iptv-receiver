package io.github.antocanza.iptvreceiver.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityVariantsTest {
    private val fullHd: (Int, String?) -> Boolean = { height, codec -> height <= 1080 && codec != "video/hevc" }
    private val all: (Int, String?) -> Boolean = { _, _ -> true }

    @Test fun bestCompatibleVariantKeepsProviderSlotAndOffersAlternatives() {
        for (type in ContentType.entries) {
            val rows = listOf("IT | Aurora [HD]", "Unrelated", "IT | Aurora 4K HEVC", "IT | Aurora FULL HD")
                .mapIndexed { index, name -> CatalogItem(index.toString(), name, type) }
            val result = groupCatalogVariants(rows, fullHd)
            assertEquals(listOf("3", "1"), result.rows.map { it.id })
            assertEquals(listOf("3", "0", "2"), result.alternatives.getValue("0").map { it.id })
            assertEquals("2", groupCatalogVariants(rows, all).rows.first().id)
        }
    }

    @Test fun doNotMergeDifferentYearsLanguagesEditionsChannelsAndCategories() {
        val first = CatalogItem("1", "IT | North HD", ContentType.MOVIE, metadata = ContentMetadata(year = 1995))
        val candidates = listOf(first, first.copy(id = "2", title = "ES | North UHD"),
            first.copy(id = "3", title = "IT | North Director's Cut FHD"),
            first.copy(id = "4", title = "IT | North FHD", metadata = ContentMetadata(year = 2024)),
            first.copy(id = "5", title = "IT | North FHD", programmeIdentity = "other"),
            first.copy(id = "6", title = "IT | North FHD", categoryId = "other"),
            first.copy(id = "7", title = "IT | North +1 HD"),
            first.copy(id = "8", title = "IT | North FHD", type = ContentType.LIVE))
        assertEquals(candidates, groupCatalogVariants(candidates, all).rows)
        assertTrue(groupCatalogVariants(listOf(first.copy(title = "Plain"), first.copy(id = "9", title = "Plain")), all)
            .alternatives.isEmpty())
    }

    @Test fun separateQualitySectionsRequireStrongIdentityAndTheSameEdition() {
        for (type in ContentType.entries) {
            val base = CatalogItem("hd", "IT | Aurora HD", type, categoryId = "1", programmeIdentity = "stable")
            val best = base.copy(id = "uhd", title = "IT | Aurora [Ultra HD] HEVC", categoryId = "2")
            val edited = best.copy(id = "extended", title = "IT | Aurora Extended 4K")
            val unrelated = best.copy(id = "different", programmeIdentity = "different")
            val group = groupCatalogVariants(listOf(base, best, edited, unrelated), all)
            assertEquals(listOf(best, edited, unrelated), group.rows)
            assertEquals(listOf(best, base), group.alternatives[base.id])
        }
    }

    @Test fun groupingKeepsMissingEpisodesSpecialsAndDifferentTitles() {
        val hd = CatalogItem("1", "Series HD", ContentType.SERIES)
        val uhd = hd.copy(id = "2", title = "Series UHD")
        val pilot = Episode("11", "Pilot", 1, 1, "mp4")
        val rows = listOf(EpisodeEdition(hd, pilot), EpisodeEdition(uhd, pilot.copy(id = "21")),
            EpisodeEdition(hd, pilot.copy(id = "12", title = "Part Two", number = 2)),
            EpisodeEdition(uhd, pilot.copy(id = "22", title = "Different", number = 2)),
            EpisodeEdition(hd, pilot.copy(id = "13", season = 2)),
            EpisodeEdition(uhd, pilot.copy(id = "23", number = 0)),
            EpisodeEdition(hd, pilot.copy(id = "14", number = 0)))
        val result = groupEpisodeVariants(rows, all)
        assertEquals(listOf("21", "12", "22", "13", "23", "14"), result.rows.map { it.episode.id })
        assertEquals("11", groupEpisodeVariants(rows, fullHd).rows.first().episode.id)
    }
}
