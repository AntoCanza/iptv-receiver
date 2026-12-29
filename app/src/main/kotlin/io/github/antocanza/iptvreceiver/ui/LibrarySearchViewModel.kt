package io.github.antocanza.iptvreceiver.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.antocanza.iptvreceiver.data.ParentalCatalogRepository
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LibraryResults(
    val query: String = "",
    val filter: ContentType? = null,
    val busy: Boolean = false,
    val matches: List<CatalogItem> = emptyList(),
    val failures: Map<ContentType, FailureReason> = emptyMap(),
) {
    val types get() = filter?.let { listOf(it) } ?: ContentType.entries
}

/** Scoped to the search destination and parental policy revision. Never save queries or catalogs. */
internal class LibrarySearchViewModel(
    private val repository: CatalogRepository,
    private val connection: ProviderConnection,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val results = MutableStateFlow(LibraryResults())
    val state = results.asStateFlow()
    private val catalogs = mutableMapOf<ContentType, List<CatalogItem>>()
    private val failures = mutableMapOf<ContentType, FailureReason>()
    private var loading: Job? = null
    private var ranking: Job? = null
    private var debounce: Job? = null

    init {
        if (repository is ParentalCatalogRepository) viewModelScope.launch {
            repository.catalogChanges(connection).collect { change ->
                if (change.categoryId != null) return@collect
                loading?.join()
                if (change.type !in catalogs) return@collect
                try {
                    catalogs[change.type] = withContext(worker) { repository.items(connection, change.type, null) }
                    failures.remove(change.type)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    catalogs.remove(change.type)
                    failures[change.type] = safeMessage(error)
                }
                rank()
            }
        }
    }

    fun search(query: String) = update(query, results.value.filter, typing = true)
    fun select(type: ContentType?) = update(results.value.query, type)
    fun retry() {
        results.value.types.forEach { failures.remove(it) }
        update(results.value.query, results.value.filter)
    }

    private fun update(query: String, filter: ContentType?, typing: Boolean = false) {
        debounce?.cancel()
        ranking?.cancel()
        val next = LibraryResults(query, filter, busy = query.isNotBlank())
        results.value = next
        if (query.isBlank()) {
            loading?.cancel()
            return
        }
        debounce = viewModelScope.launch {
            if (typing) delay(180)
            rank()
            // Avoid concurrent whole-catalog requests on lower-memory devices. Keep a request in
            // progress across edits, and decide which catalog to load next using the latest query.
            if (loading?.isActive != true) loading = viewModelScope.launch {
                while (results.value.query.isNotBlank()) {
                    val type = results.value.types.firstOrNull { it !in catalogs && it !in failures } ?: break
                    try {
                        catalogs[type] = withContext(worker) { repository.items(connection, type, null) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        failures[type] = safeMessage(error)
                    }
                    rank()
                }
            }
        }
    }

    private fun rank() {
        ranking?.cancel()
        val current = results.value
        val query = current.query.trim()
        if (query.isEmpty()) return
        val available = current.types.mapNotNull { catalogs[it] }
        val errors = failures.filterKeys { it in current.types }
        ranking = viewModelScope.launch {
            val matches = withContext(worker) {
                val filtered = available.asSequence().flatten().filter { it.matchesCatalog(query, null) }
                    .distinctBy { it.type to it.id }.toList()
                sortCatalog(filtered, CatalogSort.RELEVANCE, query)
            }
            results.value = current.copy(matches = matches, failures = errors,
                busy = available.size + errors.size < current.types.size)
        }
    }
}
