package io.github.antocanza.iptvreceiver.data

import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Episode
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import io.github.antocanza.iptvreceiver.model.ProviderException
import io.github.antocanza.iptvreceiver.model.SeriesDetails
import io.github.antocanza.iptvreceiver.ui.FakeRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QualityPlaybackTest {
    @get:Rule val folder = TemporaryFolder()
    private val user = ProviderConnection("Fixture", "https://example.test", "viewer", "test-token")
    private val series = CatalogItem("1", "Aurora HD", ContentType.SERIES, categoryId = "1")
    private val pilot = Episode("11", "Pilot", 1, 1, "mp4")
    private var seriesLookups = 0
    private val provider = object : CatalogRepository by FakeRepository() {
        override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?) =
            listOf(series.copy(type = type), series.copy(id = "2", title = "Aurora 4K", type = type),
                series.copy(id = "3", title = "Aurora FHD", type = type, isAdult = true))

        override suspend fun series(connection: ProviderConnection, item: CatalogItem): SeriesDetails {
            check(!item.isAdult)
            seriesLookups++
            val episodes = if (item.id == "1") listOf(pilot, pilot.copy(id = "12", title = "Two", number = 2))
                else listOf(pilot.copy(id = "21"))
            return SeriesDetails(item.title, "", episodes)
        }

        override fun stream(connection: ProviderConnection, item: CatalogItem, liveFormat: String) =
            PlaybackSource("https://example.test/" + item.id, item.id, item.type == ContentType.LIVE)

        override fun episodeStream(connection: ProviderConnection, episode: Episode) =
            PlaybackSource("https://example.test/" + episode.id, episode.id, false)
    }

    @Test fun legacyEpisodeKeepsItsProgressAndTheMissingEpisodeIsRecoveredFromHd() = runTest {
        val repo = ParentalCatalogRepository(provider, ParentalControls(folder.root.resolve("rules")))
        val best = repo.items(user, ContentType.SERIES, null).single()
        assertEquals("2", best.id)
        assertEquals(listOf("21", "12"), repo.series(user, best).episodes.map { it.id })
        val target = WatchTarget(series, pilot)
        assertEquals(listOf("11", "12"), repo.authorizeEpisode(user, target).map { it.id })
        assertEquals(2, seriesLookups)
        assertEquals(listOf("21", "11"), repo.playbackSources(user, target).map { it.title })
        val forged = WatchTarget(series.copy(type = ContentType.MOVIE), pilot)
        repo.items(user, ContentType.MOVIE, null)
        val error = runCatching { repo.playbackSources(user, forged) }.exceptionOrNull()
        assertEquals(FailureReason.PARENTAL_BLOCKED, (error as? ProviderException)?.reason)
    }

    @Test fun streamsRecheckParentalRulesOnEveryFallbackAndRespectDeviceLimits() = runTest {
        val controls = ParentalControls(folder.root.resolve("rules"))
        val repo = ParentalCatalogRepository(provider, controls, supports = { height, _ -> height <= 1080 })
        val type = ContentType.LIVE
        val target = WatchTarget(repo.items(user, type, null).single())
        assertEquals("1", target.item.id)
        assertEquals(emptyList<Episode>(), repo.authorizeEpisode(user, target))
        assertEquals(listOf("1", "2"), repo.playbackSources(user, target).map { it.title })
        val token = controls.create("parent-password")
        controls.update(token, category = categoryKey(user, type, "1"), blocked = true)
        val error = runCatching { repo.playbackSources(user, target) }.exceptionOrNull()
        assertEquals(FailureReason.PARENTAL_BLOCKED, (error as ProviderException).reason)
    }
}
