package io.github.antocanza.iptvreceiver.ui

import io.github.antocanza.iptvreceiver.data.PlaybackProgress
import io.github.antocanza.iptvreceiver.data.WatchHistoryEntry
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Episode
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import io.github.antocanza.iptvreceiver.model.ProviderException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeSearchTest {
    private val dispatcher = StandardTestDispatcher()
    private val connection = ProviderConnection("Demo", "https://example.invalid", "demo", "demo")
    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun `home excludes completed series even when an older episode remains unfinished`() {
        val series = CatalogItem("1", "Series", ContentType.SERIES)
        val first = Episode("1", "First", 1, 1, "mp4")
        val second = Episode("2", "Second", 1, 2, "mp4")
        val point = PlaybackProgress(20_000, 30_000)
        val movie = WatchHistoryEntry(WatchTarget(CatalogItem("1", "Film", ContentType.MOVIE)), 3, point)
        val episode = WatchHistoryEntry(WatchTarget(series, second), 5, point)
        val entries = listOf(episode.copy(progress = point.copy(completed = true)),
            WatchHistoryEntry(WatchTarget(series, first), 4, point), movie,
            WatchHistoryEntry(WatchTarget(CatalogItem("2", "Live", ContentType.LIVE)), 2, point),
            WatchHistoryEntry(WatchTarget(CatalogItem("3", "Short", ContentType.MOVIE)), 1, PlaybackProgress(900, null)))
        assertEquals(listOf(movie), continueWatching(HistoryState(false, entries)))
        assertEquals(listOf(episode, movie), continueWatching(HistoryState(false, listOf(episode) + entries)))
        assertTrue(continueWatching(HistoryState(false, entries, failed = true)).isEmpty())
    }

    @Test fun `global search loads only on demand and scopes repeated IDs by content type`() = runTest(dispatcher) {
        val repo = FakeRepository()
        val model = LibrarySearchViewModel(repo, connection, dispatcher)
        model.search("   ")
        model.select(ContentType.MOVIE)
        advanceUntilIdle()
        assertFalse(repo.itemsRequested)
        model.search("  Sample ")
        advanceUntilIdle()
        assertEquals(ContentType.MOVIE, model.state.value.matches.single().type)
        assertEquals(1, repo.requestedCategories.size)
        model.select(null)
        advanceUntilIdle()
        assertEquals(ContentType.entries, model.state.value.matches.map { it.type })
        model.search("Other")
        advanceUntilIdle()
        assertEquals(3, repo.requestedCategories.size)
        assertTrue(model.state.value.matches.all { it.id == "22" })
        assertFalse(model.state.value.busy)
    }

    @Test fun `an edit in flight ranks only the new query and clearing removes all results`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeRepository().apply { itemsGate = gate }
        val model = LibrarySearchViewModel(repo, connection, dispatcher)
        model.search("Sample")
        advanceUntilIdle()
        assertTrue(model.state.value.busy)
        model.search("Other")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("22", "22", "22"), model.state.value.matches.map { it.id })
        assertEquals(3, repo.requestedCategories.size)
        model.search("")
        advanceUntilIdle()
        assertEquals(LibraryResults(), model.state.value)
    }

    @Test fun `partial failure keeps matching results and retry reloads only unavailable type`() = runTest(dispatcher) {
        val base = FakeRepository()
        val requests = mutableListOf<ContentType>()
        val repo = object : CatalogRepository by base {
            override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?): List<CatalogItem> {
                requests += type
                if (type == ContentType.MOVIE && requests.count { it == type } == 1) {
                    throw ProviderException(FailureReason.UNAVAILABLE)
                }
                return base.items(connection, type, categoryId)
            }
        }
        val model = LibrarySearchViewModel(repo, connection, dispatcher)
        model.search("Sample")
        advanceUntilIdle()
        assertEquals(mapOf(ContentType.MOVIE to FailureReason.UNAVAILABLE), model.state.value.failures)
        assertEquals(2, model.state.value.matches.size)
        model.retry()
        advanceUntilIdle()
        assertEquals(ContentType.entries + ContentType.MOVIE, requests)
        assertTrue(model.state.value.failures.isEmpty())
        assertEquals(3, model.state.value.matches.size)
    }
}
