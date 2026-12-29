package io.github.antocanza.iptvreceiver.data

import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.Category
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import io.github.antocanza.iptvreceiver.model.ProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Only category trees and listing rows are cached. Authentication, details, guide and playback
 * always use the provider. A cold disk hit refreshes missing artwork in the background.
 */
internal class CachedCatalogRepository(
    private val source: CatalogRepository,
    directory: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) : CatalogRepository by source {
    private val snapshots = CatalogSnapshots(directory)
    private val locks = Array(32) { Mutex() }
    private val memory = LinkedHashMap<CatalogChange, CatalogPage>(16, 0.75f, true)
    private val refreshing = ConcurrentHashMap.newKeySet<CatalogChange>()
    private val retryAt = ConcurrentHashMap<CatalogChange, Long>()
    private val changed = MutableSharedFlow<CatalogChange>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val updates = changed.asSharedFlow()
    internal var onRefresh: ((CatalogChange, CatalogPage?) -> Unit)? = null
    private val generation = AtomicLong()

    override suspend fun authenticate(connection: ProviderConnection) = source.authenticate(connection).also {
        generation.incrementAndGet()
        synchronized(memory) { memory.clear() }
        retryAt.clear()
    }

    override suspend fun categories(connection: ProviderConnection, type: ContentType): List<Category> =
        read(connection, type, null, categories = true).categories

    override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?): List<CatalogItem> =
        read(connection, type, categoryId, categories = false).items

    private suspend fun read(connection: ProviderConnection, type: ContentType, categoryId: String?, categories: Boolean) =
        withContext(io) {
            val key = CatalogChange(accountKey(connection), type, categoryId, categories)
            val token = generation.get()
            val lock = locks[Math.floorMod(key.hashCode(), locks.size)]
            val previous = synchronized(memory) { memory[key] }
            if (previous != null && now() - previous.written in 0 until FRESH) return@withContext previous
            lock.withLock {
                val resident = synchronized(memory) { memory[key] }
                val existing = resident ?: snapshots.read(key)
                if (existing != null && now() - existing.written in 0 until EXPIRES) {
                    if (resident == null) retain(key, existing)
                    if ((resident == null || now() - existing.written >= FRESH) &&
                        now() >= (retryAt[key] ?: 0L) && refreshing.add(key)) {
                        scope.launch(io) {
                            try {
                                if (generation.get() == token) fetch(key, connection, token, notify = true)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                if (generation.get() == token) {
                                    retryAt[key] = now() + RETRY
                                    if (error is ProviderException && error.reason in ACCESS_FAILURES) {
                                        synchronized(memory) { memory.remove(key) }
                                        snapshots.discard(key)
                                        onRefresh?.invoke(key, null)
                                        changed.tryEmit(key)
                                    }
                                }
                            } finally {
                                refreshing.remove(key)
                            }
                        }
                    }
                    existing
                } else fetch(key, connection, token, notify = false)
            }
        }

    private suspend fun fetch(key: CatalogChange, connection: ProviderConnection, token: Long, notify: Boolean): CatalogPage {
        val page = if (key.categories) {
            val categories = source.categories(connection, key.type)
            CatalogPage(now(), categories = categories)
        } else {
            val items = source.items(connection, key.type, key.categoryId)
            CatalogPage(now(), items = items)
        }
        currentCoroutineContext().ensureActive()
        if (generation.get() != token) throw CancellationException("Session changed")
        retain(key, page)
        retryAt.remove(key)
        if (notify) {
            onRefresh?.invoke(key, page)
            changed.tryEmit(key)
        }
        scope.launch(io) {
            if (generation.get() == token && synchronized(memory) { memory[key] === page }) {
                snapshots.write(key, page, connection)
            }
        }
        return page
    }

    private fun retain(key: CatalogChange, page: CatalogPage) {
        synchronized(memory) {
            memory[key] = page
            while (memory.size > 12 || (memory.size > 1 && memory.values.sumOf { it.items.size } > 150_000)) {
                memory.remove(memory.keys.first())
            }
        }
    }

    private companion object {
        const val FRESH = 15 * 60_000L
        const val RETRY = 60_000L
        const val EXPIRES = 24 * 60 * 60_000L
        val ACCESS_FAILURES = setOf(FailureReason.ACCESS_DENIED, FailureReason.AUTHENTICATION_FAILED,
            FailureReason.EXPIRED_ACCOUNT, FailureReason.INACTIVE_ACCOUNT, FailureReason.PARENTAL_BLOCKED)
    }
}
