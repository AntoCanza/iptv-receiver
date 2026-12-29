package io.github.antocanza.iptvreceiver.data

import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.Category
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Episode
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import io.github.antocanza.iptvreceiver.model.ProviderException
import io.github.antocanza.iptvreceiver.model.Programme
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import io.github.antocanza.iptvreceiver.model.EpisodeEdition
import io.github.antocanza.iptvreceiver.model.SeriesDetails
import io.github.antocanza.iptvreceiver.model.groupCatalogVariants
import io.github.antocanza.iptvreceiver.model.groupEpisodeVariants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import java.util.concurrent.ConcurrentHashMap
import java.util.Collections
import java.util.WeakHashMap

/** Enforces the same restrictions for browsing, search, details, history and stream resolution. */
class ParentalCatalogRepository(
    private val delegate: CatalogRepository,
    private val controls: ParentalControls,
    private val supports: (Int, String?) -> Boolean = { _, _ -> true },
    private val worker: CoroutineContext = EmptyCoroutineContext,
) : CatalogRepository by delegate {
    val policy = controls.policy
    private val categories = ConcurrentHashMap<String, List<Category>>()
    private val items = ConcurrentHashMap<String, CatalogItem>()
    private val variants = ConcurrentHashMap<String, List<CatalogItem>>()
    private val episodeParents = ConcurrentHashMap<String, EpisodeEdition>()
    private val episodeVariants = ConcurrentHashMap<String, List<EpisodeEdition>>()
    // A detail screen has normally resolved these IDs just before playback. Reuse only
    // that series, only for this account, and only while all visible editions still agree.
    private data class RecentSeries(
        val account: String,
        val parents: List<CatalogItem>,
        val revision: Long,
        val episodes: List<Episode>,
        val loadedAt: Long = System.nanoTime(),
    )
    @Volatile private var recentSeries: RecentSeries? = null
    // Previewing the guide while scrolling should not retain an entire provider's schedules.
    private val programmes = Collections.synchronizedMap(object : LinkedHashMap<String, List<Programme>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Programme>>?) = size > 12
    })
    private val completeCatalogs = ConcurrentHashMap.newKeySet<String>()
    private val identities = Collections.synchronizedMap(WeakHashMap<ProviderConnection, String>())
    private val blockedCache = ConcurrentHashMap<String, Pair<Long, Set<String>>>()
    private fun identity(connection: ProviderConnection): String = identities.getOrPut(connection) { accountKey(connection) }
    private fun typeKey(connection: ProviderConnection, type: ContentType) = "${identity(connection)}:${type.name}"
    private fun itemKey(connection: ProviderConnection, item: CatalogItem) = "${typeKey(connection, item.type)}:${item.id}"
    private fun episodeKey(connection: ProviderConnection, id: String) = "${identity(connection)}:$id"

    internal fun catalogChanges(connection: ProviderConnection): Flow<CatalogChange> =
        (delegate as? CachedCatalogRepository)?.updates?.filter { it.account == identity(connection) } ?: emptyFlow()

    init {
        (delegate as? CachedCatalogRepository)?.onRefresh = { changed, page ->
            if (changed.type == ContentType.SERIES) recentSeries = null
            val type = "${changed.account}:${changed.type.name}"
            if (changed.categories) {
                if (page == null) categories.remove(type) else categories[type] = page.categories
                blockedCache.remove(type)
            } else {
                // Invalidate removed IDs even if no browse screen is currently observing this page.
                val prefix = "$type:"
                val fresh = page?.items.orEmpty().associateBy { prefix + it.id }
                for ((id, item) in items) {
                    if (!id.startsWith(prefix) || (changed.categoryId != null && changed.categoryId != item.categoryId)) continue
                    val next = fresh[id]
                    if (next == null) items.remove(id) else items[id] = next
                    if (next == null || next.title != item.title || next.categoryId != item.categoryId ||
                        next.programmeIdentity != item.programmeIdentity || next.metadata.year != item.metadata.year) {
                        variants.remove(id)?.let { stale ->
                            stale.forEach { variants.remove(prefix + it.id, stale) }
                        }
                    }
                }
                completeCatalogs.remove(type)
            }
        }
    }

    override suspend fun authenticate(connection: ProviderConnection) = delegate.authenticate(connection).also {
        categories.clear()
        items.clear()
        variants.clear()
        episodeParents.clear()
        episodeVariants.clear()
        recentSeries = null
        programmes.clear()
        completeCatalogs.clear()
        blockedCache.clear()
    }

    private suspend fun rawCategories(connection: ProviderConnection, type: ContentType): List<Category> {
        denyIfUnavailable()
        return delegate.categories(connection, type).also {
            val key = typeKey(connection, type)
            categories[key] = it
            blockedCache.remove(key)
        }
    }

    override suspend fun categories(connection: ProviderConnection, type: ContentType): List<Category> {
        val all = rawCategories(connection, type)
        val blocked = controls.policy.value.blockedIds(connection, type, all)
        return all.filterNot { it.id in blocked }
    }

    override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?): List<CatalogItem> {
        val allCategories = rawCategories(connection, type)
        if (categoryId in controls.policy.value.blockedIds(connection, type, allCategories)) return emptyList()
        val raw = delegate.items(connection, type, categoryId)
        return withContext(worker) {
            val prefix = typeKey(connection, type) + ":"
            val loaded = raw.map { item ->
                if (item.categoryId == null && categoryId != null) item.copy(categoryId = categoryId) else item
            }
            if (categoryId == null && completeCatalogs.contains(typeKey(connection, type))) {
                val present = loaded.mapTo(hashSetOf()) { prefix + it.id }
                for (id in items.keys) if (id.startsWith(prefix) && id !in present) {
                    items.remove(id)
                    variants.remove(id)
                }
            }
            val current = controls.policy.value
            val blocked = current.blockedIds(connection, type, allCategories)
            for (item in loaded) items[prefix + item.id] = item
            // Group only the visible subset. Never let a hidden edition supply the display title or artwork.
            val grouped = groupCatalogVariants(loaded.filterNot { current.blocks(it, blocked) }, supports)
            for (item in loaded) {
                val choices = grouped.alternatives[item.id]
                // A category-only lookup must not discard other quality sections already
                // identified by the full catalog. choices() rechecks the current policy.
                if (categoryId != null && item.programmeIdentity != null) {
                    val known = variants[prefix + item.id]
                    if (known != null && known.any { it.categoryId != item.categoryId } &&
                        known.any { it.id == item.id && it.title == item.title && it.programmeIdentity == item.programmeIdentity } &&
                        choices.orEmpty().all { option -> known.any { it.id == option.id } }) continue
                }
                if (choices == null) variants.remove(prefix + item.id) else variants[prefix + item.id] = choices
            }
            if (categoryId == null) completeCatalogs.add(typeKey(connection, type))
            if (controls.policy.value.revision != current.revision) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
            grouped.rows
        }
    }

    // History and favourites can both refer to entries outside the current category.
    // Index each missing type once per login, even when some saved entries no longer exist.
    private suspend fun ensureIndexed(connection: ProviderConnection, type: ContentType, ids: Collection<String>) {
        denyIfUnavailable()
        val key = typeKey(connection, type)
        if (key !in completeCatalogs && ids.any { items["$key:$it"] == null }) {
            // Index every provider ID and build alternatives from the allowed editions only.
            items(connection, type, null)
        }
    }

    suspend fun authorize(connection: ProviderConnection, item: CatalogItem): CatalogItem {
        ensureIndexed(connection, item.type, listOf(item.id))
        return requireAllowed(connection, item)
    }

    internal suspend fun savedItems(connection: ProviderConnection, type: ContentType, ids: Set<String>): List<CatalogItem> {
        ensureIndexed(connection, type, ids)
        val key = typeKey(connection, type)
        return ids.mapNotNull { id -> items["$key:$id"]?.takeIf { allowed(connection, it) } }
    }

    suspend fun visibleHistory(connection: ProviderConnection, entries: List<WatchHistoryEntry>): List<WatchHistoryEntry> {
        denyIfUnavailable()
        entries.map { it.target.item }.groupBy(CatalogItem::type).forEach { (type, group) ->
            ensureIndexed(connection, type, group.map(CatalogItem::id))
        }
        return entries.filter { entry -> items[itemKey(connection, entry.target.item)]?.let { allowed(connection, it) } == true }
    }

    override suspend fun movie(connection: ProviderConnection, item: CatalogItem) =
        delegate.movie(connection, authorize(connection, item)).also { details ->
            items[itemKey(connection, details.item)] = details.item
            requireAllowed(connection, details.item)
        }

    private fun choices(connection: ProviderConnection, item: CatalogItem): List<CatalogItem> {
        val selected = requireAllowed(connection, item)
        val alternatives = variants[itemKey(connection, selected)] ?: return listOf(selected)
        return alternatives.mapNotNull { items[itemKey(connection, it)] }.filter { allowed(connection, it) }
    }

    override suspend fun series(connection: ProviderConnection, item: CatalogItem): SeriesDetails {
        val selected = authorize(connection, item)
        if (selected.type != ContentType.SERIES) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        val revision = policy.value.revision
        val editions = mutableListOf<Pair<CatalogItem, SeriesDetails>>()
        var failure: Exception? = null
        for (parent in choices(connection, selected)) {
            try {
                editions += parent to delegate.series(connection, requireAllowed(connection, parent))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ProviderException) {
                if (error.reason == FailureReason.PARENTAL_BLOCKED) throw error
                failure = error
            }
        }
        val first = editions.firstOrNull()?.second ?: throw (failure ?: ProviderException(FailureReason.UNAVAILABLE))
        return withContext(worker) {
            val all = editions.flatMap { (parent, details) -> details.episodes.map { EpisodeEdition(parent, it) } }
                .distinctBy { it.episode.id }
            val grouped = groupEpisodeVariants(all, supports)
            if (policy.value.revision != revision) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
            for (edition in all) {
                val key = episodeKey(connection, edition.episode.id)
                episodeParents[key] = edition
                val alternatives = grouped.alternatives[edition.episode.id]
                if (alternatives == null) episodeVariants.remove(key) else episodeVariants[key] = alternatives
            }
            val merged = first.copy(
                episodes = grouped.rows.map { it.episode }.sortedWith(compareBy(Episode::season, Episode::number)),
                seasons = editions.flatMap { it.second.seasons }.distinctBy { it.number }.sortedBy { it.number },
            )
            if (failure == null) {
                recentSeries = RecentSeries(identity(connection), editions.map { it.first }, revision, merged.episodes)
            }
            merged
        }
    }

    override fun stream(connection: ProviderConnection, item: CatalogItem, liveFormat: String) =
        delegate.stream(connection, requireAllowed(connection, item), liveFormat)

    override fun episodeStream(connection: ProviderConnection, episode: Episode) =
        run {
            val edition = episodeParents[episodeKey(connection, episode.id)]
                ?: throw ProviderException(FailureReason.PARENTAL_BLOCKED)
            requireAllowed(connection, edition.parent)
            delegate.episodeStream(connection, edition.episode)
        }

    override suspend fun guide(connection: ProviderConnection, item: CatalogItem): List<Programme> =
        delegate.guide(connection, authorize(connection, item)).also { programmes[itemKey(connection, item)] = it }

    override fun catchupStream(connection: ProviderConnection, item: CatalogItem, programme: Programme): PlaybackSource {
        val channel = requireAllowed(connection, item)
        val canonical = programmes[itemKey(connection, channel)]?.firstOrNull { it == programme }
            ?: throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        return delegate.catchupStream(connection, channel, canonical)
    }

    suspend fun authorizeEpisode(connection: ProviderConnection, target: WatchTarget): List<Episode> {
        val item = authorize(connection, target.item)
        val episode = target.episode ?: return emptyList()
        if (item.type != ContentType.SERIES) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        val parents = choices(connection, item)
        val episodes = recentSeries?.takeIf {
            it.revision == policy.value.revision && it.account == identity(connection) &&
                it.parents == parents && System.nanoTime() - it.loadedAt in 0L until 60_000_000_000L
        }?.episodes ?: series(connection, item).episodes
        // History might point to the old, lower resolution ID. Keep its progress key at
        // the same position while using the best authorised stream for actual playback.
        val index = episodes.indexOfFirst { row ->
            row.id == episode.id || episodeVariants[episodeKey(connection, row.id)]?.any { it.episode.id == episode.id } == true
        }
        if (index < 0) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        val selected = episodeParents[episodeKey(connection, episode.id)] ?: throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        if (parents.none { it.id == selected.parent.id }) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        requireAllowed(connection, selected.parent)
        if (episodes[index].id == episode.id) return episodes
        return episodes.toMutableList().apply { set(index, selected.episode) }
    }

    /** In-memory only. Call after authorizeEpisode and never for archive/offline playback. */
    fun playbackSources(connection: ProviderConnection, target: WatchTarget, liveFormat: String = "m3u8"): List<PlaybackSource> {
        val parents = choices(connection, target.item)
        val episode = target.episode
        val sources = if (episode == null) {
            parents.mapNotNull { alternative { stream(connection, it, liveFormat) } }
        } else {
            if (target.item.type != ContentType.SERIES) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
            val key = episodeKey(connection, episode.id)
            val selected = episodeParents[key] ?: throw ProviderException(FailureReason.PARENTAL_BLOCKED)
            if (parents.none { it.id == selected.parent.id }) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
            (episodeVariants[key] ?: listOf(selected)).mapNotNull { edition ->
                if (parents.none { it.id == edition.parent.id }) null
                else alternative { episodeStream(connection, edition.episode) }
            }
        }
        if (sources.isEmpty()) throw ProviderException(FailureReason.INVALID_STREAM)
        return sources.distinctBy { it.url }
    }

    private inline fun alternative(resolve: () -> PlaybackSource): PlaybackSource? = try {
        resolve()
    } catch (error: ProviderException) {
        if (error.reason != FailureReason.INVALID_STREAM) throw error
        null
    }

    private fun requireAllowed(connection: ProviderConnection, item: CatalogItem): CatalogItem {
        val canonical = items[itemKey(connection, item)] ?: throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        if (!allowed(connection, canonical)) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        return canonical
    }

    private fun allowed(connection: ProviderConnection, item: CatalogItem): Boolean {
        val policy = controls.policy.value
        val key = typeKey(connection, item.type)
        val allCategories = categories[key] ?: return false
        val cached = blockedCache[key]
        val blocked = if (cached?.first == policy.revision) cached.second else
            policy.blockedIds(connection, item.type, allCategories).also { blockedCache[key] = policy.revision to it }
        return !policy.blocks(item, blocked)
    }

    private fun denyIfUnavailable() {
        if (controls.policy.value.storageFailed) throw ProviderException(FailureReason.PARENTAL_BLOCKED)
    }
}
