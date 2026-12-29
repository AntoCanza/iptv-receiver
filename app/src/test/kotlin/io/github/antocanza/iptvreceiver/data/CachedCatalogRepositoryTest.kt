package io.github.antocanza.iptvreceiver.data

import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.Category
import io.github.antocanza.iptvreceiver.model.ContentMetadata
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import io.github.antocanza.iptvreceiver.model.ProviderException
import io.github.antocanza.iptvreceiver.ui.FakeRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class CachedCatalogRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val user = ProviderConnection("Fixture", "https://example.test", "viewer123", "test-token")
    private val other = ProviderConnection("Fixture", user.serverUrl, "other123", user.password)
    private val type = ContentType.MOVIE
    private val item = CatalogItem("11", "Aurora HD", type, extension = "mp4", categoryId = "22",
        metadata = ContentMetadata(2020, 7.0, listOf("Adventure")), isAdult = true, programmeIdentity = "tmdb-1")

    @Test fun snapshotsRetainClassificationAndNeverWriteLinksOrCredentials() {
        val key = CatalogChange(accountKey(user), type, null, false)
        val store = CatalogSnapshots(folder.root)
        val url = user.serverUrl + "/" + user.username + "/" + user.password
        val withLinks = item.copy(imageUrl = url, imageFallbackUrls = listOf(url),
            metadata = item.metadata.copy(backdropUrls = listOf(url), trailerUrl = url))
        store.write(key, CatalogPage(100L, items = listOf(withLinks)), user)
        assertEquals(listOf(item), store.read(key)?.items)
        assertNull(store.read(key.copy(account = accountKey(other))))
        assertNull(store.read(key.copy(categoryId = "22")))
        assertNull(store.read(key.copy(type = ContentType.SERIES)))
        val file = folder.root.listFiles()!!.single()
        val contents = file.readText(Charsets.ISO_8859_1)
        listOf(user.username, user.password, user.serverUrl).forEach { assertFalse(contents.contains(it)) }
        val corrupted = file.readBytes()
        corrupted[corrupted.lastIndex] = (corrupted.last() + 1).toByte()
        file.writeBytes(corrupted)
        assertNull(store.read(key))
        assertFalse(file.exists())
    }

    @Test fun cacheReturnsImmediatelyAfterReopeningThenRefreshesOnlyOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var calls = 0
        val refreshed = CompletableDeferred<Unit>()
        val source = object : CatalogRepository by FakeRepository() {
            override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?): List<CatalogItem> {
                if (++calls == 1) return listOf(item)
                refreshed.await()
                return listOf(item.copy(id = "12"))
            }
        }
        val initial = CachedCatalogRepository(source, folder.root, this, dispatcher)
        assertEquals(listOf(item), initial.items(user, type, null))
        advanceUntilIdle()
        val reopened = CachedCatalogRepository(source, folder.root, this, dispatcher)
        assertEquals(listOf(item), reopened.items(user, type, null))
        assertEquals(listOf(item), reopened.items(user, type, null))
        refreshed.complete(Unit)
        advanceUntilIdle()
        assertEquals("12", reopened.items(user, type, null).single().id)
        assertEquals(2, calls)
    }

    @Test fun staleDataHasBoundedLifetimeAndTransientFailureDoesNotEraseLastValidPage() = runTest {
        var time = 0L
        val source = FakeRepository()
        val repo = CachedCatalogRepository(source, folder.root, this, StandardTestDispatcher(testScheduler)) { time }
        val original = repo.items(user, type, null)
        advanceUntilIdle()
        source.failItems = true
        time += 16 * 60_000L
        assertEquals(original, repo.items(user, type, null))
        advanceUntilIdle()
        assertEquals(2, source.requestedCategories.size)
        assertEquals(original, repo.items(user, type, null))
        advanceUntilIdle()
        assertEquals(2, source.requestedCategories.size)
        time += 24 * 60 * 60_000L
        val error = runCatching { repo.items(user, type, null) }.exceptionOrNull()
        assertEquals(FailureReason.UNAVAILABLE, (error as ProviderException).reason)
    }

    @Test fun persistedTreeDoesNotBypassAdultOrDescendantFiltering() = runTest {
        val source = FakeRepository().apply {
            categoryList = listOf(Category("1", "Archive", null, isAdult = true), Category("2", "Child", "1"))
        }
        val directory = folder.newFolder()
        val dispatcher = StandardTestDispatcher(testScheduler)
        CachedCatalogRepository(source, directory, this, dispatcher).categories(user, type)
        advanceUntilIdle()
        source.fail = true
        val repo = ParentalCatalogRepository(CachedCatalogRepository(source, directory, this, dispatcher),
            ParentalControls(folder.root.resolve("rules")))
        assertTrue(repo.categories(user, type).isEmpty())
        assertTrue(repo.items(user, type, "2").isEmpty())
        assertFalse(source.itemsRequested)
    }
}
