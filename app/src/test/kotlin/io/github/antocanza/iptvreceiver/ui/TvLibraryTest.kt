package io.github.antocanza.iptvreceiver.ui

import io.github.antocanza.iptvreceiver.data.DownloadStatus
import io.github.antocanza.iptvreceiver.model.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvLibraryTest {
    private val first = Episode("a", "One", 1, 1, "mp4")
    private val second = Episode("b", "Two", 1, 2, "mp4")
    private val nextSeason = Episode("c", "Three", 2, 1, "mp4")

    @Test fun `TV play follows the highlighted episode even when the previous recommendation changes`() {
        val season = listOf(first, second)
        assertEquals(second, tvSeasonEpisode(season, null, second))
        assertEquals(first, tvSeasonEpisode(season, first.id, second))
        assertEquals(second, tvSeasonEpisode(season, "missing", second))
    }

    @Test fun `another season and a removed episode cannot leave a hidden target on the play button`() {
        assertEquals(nextSeason, tvSeasonEpisode(listOf(nextSeason), first.id, second))
        assertEquals(first, tvSeasonEpisode(listOf(first), second.id, second))
        assertNull(tvSeasonEpisode(emptyList(), first.id, second))
    }

    @Test fun `download focus restores restart only for allowed ready files`() {
        for (status in DownloadStatus.entries) {
            for (allowed in listOf(false, true)) {
                assertEquals(allowed && status == DownloadStatus.READY,
                    DownloadFocus.Restart.forStatus(status, allowed) == DownloadFocus.Restart)
                assertEquals(DownloadFocus.Title, DownloadFocus.Title.forStatus(status, allowed))
            }
        }
    }

    @Test fun `blocked missing and removing downloads default to selection instead of removal`() {
        assertEquals(DownloadFocus.Title, DownloadFocus.Primary.forStatus(DownloadStatus.READY, false))
        assertEquals(DownloadFocus.Title, DownloadFocus.Primary.forStatus(DownloadStatus.FAILED, false))
        assertEquals(DownloadFocus.Title, DownloadFocus.Restart.forStatus(DownloadStatus.MISSING, true))
        assertEquals(DownloadFocus.Title, DownloadFocus.Primary.forStatus(DownloadStatus.DELETING, true))
        assertEquals(DownloadFocus.Primary, DownloadFocus.Restart.forStatus(DownloadStatus.DOWNLOADING, true))
        assertEquals(DownloadFocus.Primary, DownloadFocus.Primary.forStatus(DownloadStatus.PAUSED, true))
        assertEquals(DownloadFocus.Primary, DownloadFocus.Primary.forStatus(DownloadStatus.READY, true))
    }
}
