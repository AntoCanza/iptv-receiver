package io.github.antocanza.iptvreceiver.ui

import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.data.DownloadEntry
import io.github.antocanza.iptvreceiver.data.DownloadStatus
import io.github.antocanza.iptvreceiver.data.ParentalPolicy
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextEpisodeTest {
    private val item = CatalogItem("show", "Show", ContentType.SERIES)
    private fun episode(season: Int, number: Int) = Episode("$season-$number", "Chapter", season, number, "mp4")
    private val episodes = listOf(episode(10, 1), episode(2, 10), episode(2, 9), episode(3, 1), episode(0, 4), episode(2, 1))

    @Test fun `plays in numeric order even across seasons and never loops to the start`() {
        fun next(s: Int, n: Int) = followingEpisode(WatchTarget(item, episode(s, n)), episodes)?.episode
        assertEquals(episode(2, 10), next(2, 9))
        assertEquals(episode(3, 1), next(2, 10))
        assertEquals(episode(10, 1), next(3, 1))
        assertNull(next(10, 1))
    }

    @Test fun `ignores special episodes and alternate qualities of the same episode`() {
        val ep = episode(2, 10)
        assertNull(followingEpisode(WatchTarget(item, ep), listOf(ep.copy(id = "fhd"))))
        assertNull(followingEpisode(WatchTarget(item, episode(0, 4)), episodes))
        assertNull(followingEpisode(WatchTarget(item), episodes))
    }

    @Test fun `offline queue stays in the account and cannot skip a gap or play a blocked file`() {
        fun entry(number: Int) = DownloadEntry("id-$number", "a", WatchTarget(item, episode(1, number)),
            emptyList(), "demo", DownloadStatus.READY)
        val allowed = ParentalPolicy()
        val files = listOf(entry(2).copy(account = "b"), entry(2).copy(status = DownloadStatus.MISSING),
            entry(3), entry(2).copy(target = WatchTarget(item.copy(isAdult = true), episode(1, 2))))
        assertNull(followingDownload(entry(1), files, "a", allowed))
        val second = entry(2)
        assertEquals(second, followingDownload(entry(1), files + second, "a", allowed))
        assertNull(followingDownload(entry(1), files + second, "b", allowed))
    }
}
