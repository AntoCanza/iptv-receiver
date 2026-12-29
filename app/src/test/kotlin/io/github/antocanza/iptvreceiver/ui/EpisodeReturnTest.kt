package io.github.antocanza.iptvreceiver.ui

import io.github.antocanza.iptvreceiver.data.PlaybackProgress
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeReturnTest {
    private val show = CatalogItem("series", "Show", ContentType.SERIES)
    private val played = Episode("last", "Last", 2, 15, "mp4")
    private val next = Episode("next", "Next", 3, 1, "mp4")

    @Test fun `completion advances Continue but leaves Back on the episode just watched`() {
        val episodes = listOf(next, played)
        val points = mapOf(WatchTarget(show, played).key to
            PlaybackProgress(100_000, 100_000, completed = true, lastPlayedAtMillis = 300))
        val suggested = continueEpisode(show, episodes, points)
        assertEquals(next, suggested)
        val anchor = checkNotNull(episodeById(episodes, played.id))
        val season = episodes.filter { it.season == anchor.season }
        assertSame(played, tvSeasonEpisode(season, anchor.id, suggested))
    }

    @Test fun `a history shortcut uses the current series and never revives a missing episode`() {
        val updated = played.copy(season = 0, number = 1, title = "Special")
        val episodes = listOf(next, updated)
        assertSame(updated, episodeById(episodes, played.id))
        assertNull(episodeById(episodes, null))
        assertNull(episodeById(episodes, ""))
        assertNull(episodeById(listOf(next), played.id))
    }

    @Test fun `episode scrolling accounts for the season picker optional tabs and narrow heading`() {
        assertEquals(1, episodeListStart(wide = true, hasAbout = false))
        assertEquals(2, episodeListStart(wide = true, hasAbout = true))
        assertEquals(2, episodeListStart(wide = false, hasAbout = false))
        assertEquals(3, episodeListStart(wide = false, hasAbout = true))
    }

    @Test fun `touch return reveals clipped rows while TV can focus a partially visible episode`() {
        assertFalse(episodeRowVisible(490, 710, -16, 500, tv = false))
        assertFalse(episodeRowVisible(-24, 180, -16, 500, tv = false))
        assertTrue(episodeRowVisible(-16, 500, -16, 500, tv = false))
        assertTrue(episodeRowVisible(490, 710, -16, 500, tv = true))
        assertFalse(episodeRowVisible(500, 720, -16, 500, tv = true))
    }
}
