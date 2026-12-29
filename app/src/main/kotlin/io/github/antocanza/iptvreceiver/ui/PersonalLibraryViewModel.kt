package io.github.antocanza.iptvreceiver.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.antocanza.iptvreceiver.data.*
import io.github.antocanza.iptvreceiver.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Providers may publish several bitrates or replace the stream ID for the same episode.
// Compare the episode position for notifications, but always play its current provider ID.
private val Episode.noticeKey: String
    get() = if (season > 0 && number > 0) "s${season}e$number" else "id:$id"

internal data class LibraryState(
    val data: PersonalLibraryData = PersonalLibraryData(),
    val loaded: Boolean = false,
    val visible: Map<LibraryRef, CatalogItem> = emptyMap(),
    val next: Map<List<String>, WatchTarget> = emptyMap(),
    val alerts: List<WatchTarget> = emptyList(),
    val checking: Boolean = false,
    val loadFailed: Boolean = false,
    val saveFailed: Boolean = false,
) {
    fun items(list: SavedList) = data.items(list).mapNotNull { visible[it] }
}

internal fun resumeShelf(history: HistoryState, state: LibraryState): List<WatchHistoryEntry> {
    if (history.failed) return emptyList()
    return history.entries.asSequence()
        .filter { it.target.item.type != ContentType.LIVE }
        .distinctBy { it.target.item.libraryRef }
        .filter { it.watchedAtMillis > (state.data.hidden[it.target.item.libraryRef] ?: Long.MIN_VALUE) }
        .mapNotNull { entry ->
            when {
                entry.progress?.canResume == true -> entry
                entry.progress?.completed == true -> state.next[entry.target.key]?.let { entry.copy(target = it, progress = null) }
                else -> null
            }
        }.take(8).toList()
}

internal class PersonalLibraryViewModel(
    private val repository: CatalogRepository,
    private val connection: ProviderConnection,
    private val store: PersonalLibraryStore,
    private val progress: PlaybackProgressStore,
) : ViewModel() {
    private val stateFlow = MutableStateFlow(LibraryState())
    val state = stateFlow.asStateFlow()
    private val writes = Mutex()
    private val remembered = mutableMapOf<String, List<Episode>>()

    private suspend fun persist(change: (PersonalLibraryData) -> PersonalLibraryData) = writes.withLock {
        val saved = store.update(change)
        stateFlow.update { state ->
            state.copy(data = saved, loaded = true, alerts = state.alerts.filter { target ->
                target.episode?.noticeKey in saved.shows[target.item.id]?.unread.orEmpty()
            })
        }
    }

    private fun edit(change: (PersonalLibraryData) -> PersonalLibraryData) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                persist(change)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                stateFlow.update { it.copy(saveFailed = true) }
            }
        }
    }

    fun dismissError() = stateFlow.update { it.copy(saveFailed = false) }

    fun toggle(item: CatalogItem, list: SavedList, episodes: List<Episode>? = null) = edit { current ->
        val changed = current.toggle(list, item.libraryRef)
        if (item.type == ContentType.SERIES && !episodes.isNullOrEmpty() && item.id !in changed.shows) {
            val baseline = EpisodeBaseline(episodes.mapTo(mutableSetOf()) { it.noticeKey }, emptySet(), System.currentTimeMillis())
            changed.copy(shows = changed.shows + (item.id to baseline))
        } else changed
    }

    fun swap(list: SavedList, item: CatalogItem, adjacent: CatalogItem) =
        edit { it.swap(list, item.libraryRef, adjacent.libraryRef) }

    // Hide this viewing only. A future playback start has a newer timestamp.
    fun hide(entry: WatchHistoryEntry) = edit {
        it.copy(hidden = it.hidden + (entry.target.item.libraryRef to entry.watchedAtMillis))
    }

    fun restoreHidden() = edit { it.copy(hidden = emptyMap()) }

    fun acknowledge(target: WatchTarget) = edit { current ->
        val previous = current.shows[target.item.id] ?: return@edit current
        val id = target.episode?.noticeKey ?: return@edit current
        current.copy(shows = current.shows + (target.item.id to previous.copy(unread = previous.unread - id)))
    }

    private suspend fun readLibrary() = writes.withLock {
        store.read().also { saved -> stateFlow.update { it.copy(data = saved, loaded = true) } }
    }

    /** Restore local membership without scheduling provider requests outside Home. */
    suspend fun loadSaved() {
        if (stateFlow.value.loaded) return
        try {
            withContext(Dispatchers.IO) { readLibrary() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            stateFlow.update { it.copy(loadFailed = true) }
        }
    }

    /** Only an active Home calls this. Each provider request is cancellable on leaving Home. */
    suspend fun refresh(history: HistoryState, manual: Boolean) = withContext(Dispatchers.IO) {
        stateFlow.update { it.copy(checking = true, loadFailed = false) }
        try {
            refreshVisible(history, manual)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            stateFlow.update { it.copy(loadFailed = true) }
        } finally {
            stateFlow.update { it.copy(checking = false) }
        }
    }

    private suspend fun refreshVisible(history: HistoryState, manual: Boolean) {
        val data = readLibrary()
        val points = progress.load(connection)
        val followed = linkedSetOf<LibraryRef>()
        val latest = history.entries.filter { it.target.item.type == ContentType.SERIES }.distinctBy { it.target.item.id }
        latest.forEach { followed += it.target.item.libraryRef }
        followed += data.favorites
        followed += data.watchLater
        // Bookmarks can outlive the 180-day history window.
        val seen = mutableMapOf<String, MutableSet<String>>()
        for ((key, point) in points) {
            if (key.size != 3 || key[0] != ContentType.SERIES.name) continue
            if (point.lastPlayedAtMillis != null || point.watched) {
                followed += LibraryRef(ContentType.SERIES, key[1])
                seen.getOrPut(key[1]) { mutableSetOf() }.add(key[2])
            }
        }

        // A playback started outside the News tab still consumes its notification, even
        // before the next network check. Use the actual episode position across variants.
        val viewed = (history.entries.map { it.target } + stateFlow.value.alerts).mapNotNull { target ->
            val episode = target.episode ?: return@mapNotNull null
            if (episode.id !in seen[target.item.id].orEmpty()) return@mapNotNull null
            target.item.id to episode.noticeKey
        }.groupBy({ it.first }, { it.second })
        if (viewed.any { (id, keys) -> data.shows[id]?.unread?.any { it in keys } == true }) {
            persist { current ->
                current.copy(shows = current.shows.mapValues { (id, baseline) ->
                    val keys = viewed[id] ?: return@mapValues baseline
                    baseline.copy(unread = baseline.unread - keys.toSet())
                })
            }
        }

        // Stored IDs never supply display data. Re-resolve against the current filtered catalog.
        val resolved = mutableMapOf<LibraryRef, CatalogItem>()
        for (keys in followed.groupBy { it.type }.values) {
            currentCoroutineContext().ensureActive()
            try {
                repository.resolveLibraryItems(connection, keys).associateByTo(resolved) { it.libraryRef }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                stateFlow.update { it.copy(loadFailed = true) }
            }
        }
        val series = resolved.values.filter { it.type == ContentType.SERIES }
        val ids = series.mapTo(mutableSetOf()) { it.id }
        val finished = latest.filter { it.progress?.completed == true && it.target.episode != null }
            .take(8).associateBy { it.target.item.id }
        remembered.keys.retainAll(finished.keys)
        stateFlow.update { state ->
            state.copy(visible = resolved, next = state.next.filterValues { it.item.id in ids },
                alerts = state.alerts.filter { it.item.id in ids })
        }
        val now = System.currentTimeMillis()
        val checks = series.sortedWith(compareBy<CatalogItem> { it.id !in finished }
            .thenBy { data.shows[it.id]?.checkedAt ?: 0L })
        var requested = 0
        for (item in checks) {
            currentCoroutineContext().ensureActive()
            val id = item.id
            val previous = stateFlow.value.data.shows[id]
            val due = previous == null || now - previous.checkedAt !in 0L until CHECK_INTERVAL
            val requiresDetails = id in finished && id !in remembered ||
                previous?.unread?.isNotEmpty() == true && stateFlow.value.alerts.none { it.item.id == id }
            val fetch = manual || due || requiresDetails
            if (!fetch && id !in remembered) continue
            if (!manual && fetch && requested >= 12) continue
            try {
                val episodes = if (fetch) {
                    if (requested++ > 0) delay(300)
                    repository.series(connection, item).episodes
                } else remembered.getValue(id)
                if (episodes.isEmpty()) continue
                currentCoroutineContext().ensureActive()
                if (id in finished) remembered[id] = episodes
                val watched = episodes.filter { points[WatchTarget(item, it).key]?.watched == true }
                    .mapTo(mutableSetOf()) { it.noticeKey }
                val played = episodes.filter { it.id in seen[id].orEmpty() }.mapTo(mutableSetOf()) { it.noticeKey }
                val last = finished[id]?.target
                val next = last?.let {
                    followingEpisode(WatchTarget(item, it.episode), episodes.filterNot { episode -> episode.noticeKey in watched })
                }
                val keys = episodes.mapTo(mutableSetOf()) { it.noticeKey }
                if (fetch) persist { latestData ->
                    val baseline = observedEpisodes(latestData.shows[id], keys, played, now)
                    latestData.copy(shows = latestData.shows + (id to baseline))
                }
                stateFlow.update { state ->
                    val unread = state.data.shows[id]?.unread.orEmpty()
                    val notices = episodes.filter { it.noticeKey in unread && it.noticeKey !in played }
                        .distinctBy { it.noticeKey }.sortedWith(compareBy(Episode::season, Episode::number))
                        .map { WatchTarget(item, it) }
                    val others = state.next.filterValues { it.item.id != id }
                    state.copy(next = if (last == null || next == null) others else others + (last.key to next),
                        alerts = state.alerts.filterNot { it.item.id == id } + notices)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                stateFlow.update { it.copy(loadFailed = true) }
            }
        }
    }

    companion object {
        const val CHECK_INTERVAL = 6 * 60 * 60 * 1000L
    }
}
