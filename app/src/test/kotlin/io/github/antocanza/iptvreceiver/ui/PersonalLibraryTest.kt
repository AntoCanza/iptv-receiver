package io.github.antocanza.iptvreceiver.ui

import io.github.antocanza.iptvreceiver.data.*
import io.github.antocanza.iptvreceiver.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PersonalLibraryTest {
    @get:Rule val folder = TemporaryFolder()
    private val account = ProviderConnection("Fixture", "https://demo.invalid", "viewer-one", "local-placeholder")
    private val show = CatalogItem("11", "Test show", ContentType.SERIES, categoryId = "1")
    private val first = Episode("100", "Sample episode", 1, 1, "mp4")
    private val second = first.copy(id = "101", number = 2)
    private val third = first.copy(id = "104", season = 2)

    @Test fun legacyFavouritesAreImportedOncePerAccountBeforeHomeIsOpened() = runBlocking {
        val dir = folder.newFolder()
        val other = ProviderConnection("Fixture", account.serverUrl, "viewer-two", "local-placeholder")
        val legacy = mapOf(
            accountKey(account) to listOf("LIVE:11", "SERIES:11", "LIVE:11", "BAD:11", "LIVE:", "MOVIE",
                "MOVIE:https://demo.invalid/live", "MOVIE:edition:12"),
            accountKey(other) to listOf("MOVIE:22"),
        )
        fun store(connection: ProviderConnection) = PersonalLibraryStore(dir, connection) { legacy.getValue(it) }
        val live = LibraryRef(ContentType.LIVE, "11")
        val movie = LibraryRef(ContentType.MOVIE, "edition:12")
        val model = PersonalLibraryViewModel(FakeRepository(), account, store(account), FilePlaybackProgressStore(folder.newFolder()))
        model.loadSaved()
        assertTrue(model.state.value.loaded)
        assertEquals(listOf(live, show.libraryRef, movie), model.state.value.data.favorites)
        assertTrue(model.state.value.visible.isEmpty())
        assertEquals(listOf(LibraryRef(ContentType.MOVIE, "22")), store(other).read().favorites)
        store(account).update { it.toggle(SavedList.Favorites, live) }
        assertEquals(listOf(show.libraryRef, movie), store(account).read().favorites)
    }

    @Test fun existingVersionOneLibraryKeepsItsOrderWatchlistAndEpisodeStateDuringImport() {
        val dir = folder.newFolder()
        val file = dir.resolve(accountKey(account) + ".bin")
        // The 0.3.0 binary fixture predates the 0.2.1 preference import.
        writePrivateData(file) { out ->
            out.writeInt(1)
            out.writeInt(1)
            out.writeUTF("SERIES")
            out.writeUTF("11")
            out.writeInt(1)
            out.writeUTF("MOVIE")
            out.writeUTF("22")
            out.writeInt(1)
            out.writeUTF("SERIES")
            out.writeUTF("11")
            out.writeLong(33)
            out.writeInt(1)
            out.writeUTF("11")
            out.writeLong(44)
            out.writeInt(1)
            out.writeUTF("s1e1")
            out.writeInt(1)
            out.writeUTF("s1e1")
        }
        val movie = LibraryRef(ContentType.MOVIE, "22")
        val expected = PersonalLibraryData(
            favorites = listOf(show.libraryRef, movie, LibraryRef(ContentType.LIVE, "33")),
            watchLater = listOf(movie),
            hidden = mapOf(show.libraryRef to 33L),
            shows = mapOf(show.id to EpisodeBaseline(setOf("s1e1"), setOf("s1e1"), 44)),
        )
        val store = PersonalLibraryStore(dir, account) { listOf("MOVIE:22", "SERIES:11", "LIVE:33") }
        assertEquals(expected, store.read())
        assertEquals(expected, PersonalLibraryStore(dir, account) { error("Repeated import") }.read())
    }

    @Test fun failedOrUnknownLibraryDataCannotBeOverwrittenByPreferenceImport() {
        val dir = folder.newFolder()
        val file = dir.resolve(accountKey(account) + ".bin")
        val store = PersonalLibraryStore(dir, account) { listOf("LIVE:11") }
        for (version in listOf(1, 99)) {
            writePrivateData(file) { it.writeInt(version) }
            val original = file.readBytes()
            assertTrue(runCatching { store.update { it.toggle(SavedList.Favorites, show.libraryRef) } }.isFailure)
            assertArrayEquals(original, file.readBytes())
        }
    }

    @Test fun listsKeepIndependentOrderAcrossRestartsAndAccounts() {
        val dir = folder.newFolder()
        val store = PersonalLibraryStore(dir, account)
        val a = show.libraryRef
        val b = LibraryRef(ContentType.LIVE, "11")
        val c = LibraryRef(ContentType.MOVIE, "22")
        store.update {
            it.toggle(SavedList.Favorites, a).toggle(SavedList.Favorites, b)
                .toggle(SavedList.Favorites, c).toggle(SavedList.WatchLater, b)
        }
        // A parental lock on b must not make it the destination of a visible move.
        store.update { it.swap(SavedList.Favorites, a, c) }
        val again = PersonalLibraryStore(dir, account).read()
        assertEquals(listOf(c, b, a), again.favorites)
        assertEquals(listOf(b), again.watchLater)
        assertTrue(again.toggle(SavedList.WatchLater, b).watchLater.isEmpty())
        val other = ProviderConnection("Fixture", account.serverUrl, "viewer-two", "local-placeholder")
        assertEquals(PersonalLibraryData(), PersonalLibraryStore(dir, other).read())
        val bytes = dir.listFiles()!!.single().readText(Charsets.ISO_8859_1)
        listOf(account.serverUrl, account.username, account.password, show.title).forEach { assertFalse(it in bytes) }
        assertTrue(runCatching {
            store.update { it.toggle(SavedList.Favorites, LibraryRef(ContentType.LIVE, "https://demo.invalid/live")) }
        }.isFailure)
        assertEquals(again, store.read())
    }

    @Test fun initialSnapshotIsSilentAndOnlyGenuinelyNewUnseenEpisodesAreAnnounced() {
        val baseline = observedEpisodes(null, setOf("a", "b"), emptySet(), 1)
        assertTrue(baseline.unread.isEmpty())
        val change = observedEpisodes(baseline, setOf("b", "c", "d"), setOf("d"), 2)
        assertEquals(setOf("c"), change.unread)
        val restored = observedEpisodes(change.copy(unread = emptySet()), setOf("a", "b", "c", "d"), emptySet(), 3)
        assertTrue(restored.unread.isEmpty())
    }

    @Test fun hidingDoesNotAlterProgressAndReplayingStartsANewViewing() {
        val target = WatchTarget(show, first)
        val point = PlaybackProgress(10_000L, 100_000L)
        val entry = WatchHistoryEntry(target, 100L, point)
        val state = LibraryState(data = PersonalLibraryData(hidden = mapOf(show.libraryRef to 100L)))
        assertTrue(resumeShelf(HistoryState(false, listOf(entry)), state).isEmpty())
        assertSame(point, resumeShelf(HistoryState(false, listOf(entry.copy(watchedAtMillis = 101L))), state).single().progress)
        assertTrue(resumeShelf(HistoryState(false, listOf(entry), failed = true), LibraryState()).isEmpty())
    }

    @Test fun watchedSeriesFindsNextRegularEpisodeAndPersistsUnreadAlerts() = runBlocking {
        val dir = folder.newFolder()
        val store = PersonalLibraryStore(dir, account)
        val progress = FilePlaybackProgressStore(folder.newFolder())
        val target = WatchTarget(show, first)
        val done = PlaybackProgress(100_000, 100_000, completed = true, lastPlayedAtMillis = 2)
        progress.save(account, target, done)
        progress.setWatched(account, WatchTarget(show, second), true)
        val history = HistoryState(false, listOf(WatchHistoryEntry(target, 100, done)))
        var episodes = listOf(first, second)
        var calls = 0
        val source = object : CatalogRepository by FakeRepository() {
            override suspend fun series(connection: ProviderConnection, item: CatalogItem): SeriesDetails {
                calls++
                return SeriesDetails(item.title, "", episodes)
            }
        }
        fun model() = PersonalLibraryViewModel(source, account, store, progress)
        val initial = model()
        initial.refresh(history, false)
        initial.refresh(history, false)
        assertEquals(1, calls)
        assertTrue(initial.state.value.alerts.isEmpty())
        assertTrue(resumeShelf(history, initial.state.value).isEmpty())
        episodes = listOf(third, third.copy(id = "105"), second, first)
        initial.refresh(history, true)
        val next = resumeShelf(history, initial.state.value).single()
        assertNull(next.progress)
        assertEquals(third, next.target.episode)
        val reopened = model()
        reopened.refresh(history, false)
        assertEquals(third, reopened.state.value.alerts.single().episode)
        val started = PlaybackProgress(10_000, 100_000, lastPlayedAtMillis = 200)
        progress.save(account, next.target, started)
        reopened.refresh(HistoryState(false, listOf(WatchHistoryEntry(next.target, 200, started))), false)
        assertTrue(reopened.state.value.alerts.isEmpty())
        assertTrue(store.read().shows.getValue(show.id).unread.isEmpty())
    }

    @Test fun filteredAndMissingSeriesCannotAppearOrTriggerDetailsRequests() = runBlocking {
        val store = PersonalLibraryStore(folder.newFolder(), account)
        store.update { it.copy(favorites = listOf(show.libraryRef, LibraryRef(ContentType.SERIES, "missing"))) }
        var detailRequested = false
        val source = object : CatalogRepository by FakeRepository() {
            override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?) =
                listOf(show.copy(isAdult = true))
            override suspend fun series(connection: ProviderConnection, item: CatalogItem): SeriesDetails {
                detailRequested = true
                return SeriesDetails("hidden", "", listOf(first))
            }
        }
        val repository = ParentalCatalogRepository(source, ParentalControls(folder.root.resolve("policy.bin")))
        val model = PersonalLibraryViewModel(repository, account, store, FilePlaybackProgressStore(folder.newFolder()))
        model.refresh(HistoryState(busy = false), true)
        assertTrue(model.state.value.items(SavedList.Favorites).isEmpty())
        assertTrue(model.state.value.alerts.isEmpty())
        assertFalse(detailRequested)
    }
}
