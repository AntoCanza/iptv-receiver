package io.github.antocanza.iptvreceiver.data

import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import java.io.DataInputStream
import java.io.File

internal data class LibraryRef(val type: ContentType, val id: String)

internal val CatalogItem.libraryRef get() = LibraryRef(type, id)

internal enum class SavedList { Favorites, WatchLater }

internal data class EpisodeBaseline(
    val known: Set<String>,
    val unread: Set<String>,
    val checkedAt: Long,
)

// The first observation is a baseline. A temporarily missing episode must not be announced twice.
internal fun observedEpisodes(previous: EpisodeBaseline?, ids: Set<String>, played: Set<String>, now: Long): EpisodeBaseline {
    val added = if (previous == null) emptySet() else ids - previous.known
    return EpisodeBaseline(previous?.known.orEmpty() + ids,
        (previous?.unread.orEmpty() + added).intersect(ids) - played, now)
}

internal data class PersonalLibraryData(
    val favorites: List<LibraryRef> = emptyList(),
    val watchLater: List<LibraryRef> = emptyList(),
    val hidden: Map<LibraryRef, Long> = emptyMap(),
    val shows: Map<String, EpisodeBaseline> = emptyMap(),
) {
    fun items(list: SavedList) = if (list == SavedList.Favorites) favorites else watchLater

    private fun replace(list: SavedList, value: List<LibraryRef>) =
        if (list == SavedList.Favorites) copy(favorites = value) else copy(watchLater = value)

    fun toggle(list: SavedList, key: LibraryRef): PersonalLibraryData {
        val entries = items(list)
        return replace(list, if (key in entries) entries - key else entries + key)
    }

    // Swap visible neighbours, leaving any currently restricted entries in their original slots.
    fun swap(list: SavedList, key: LibraryRef, neighbour: LibraryRef): PersonalLibraryData {
        val entries = items(list).toMutableList()
        val from = entries.indexOf(key)
        val to = entries.indexOf(neighbour)
        if (from < 0 || to < 0 || from == to) return this
        entries[from] = neighbour
        entries[to] = key
        return replace(list, entries)
    }
}

/** App-private, atomic, versioned data. No titles, provider addresses, artwork or playback URLs. */
internal class PersonalLibraryStore(
    directory: File,
    connection: ProviderConnection,
    private val legacyFavouriteKeys: (String) -> List<String> = { emptyList() },
) {
    private val account = accountKey(connection)
    private val file = directory.resolve("$account.bin")

    fun read(): PersonalLibraryData = synchronized(lock) {
        val (version, current) = if (file.exists()) readFile() else 0 to PersonalLibraryData()
        if (version == VERSION) return current

        // The format version doubles as a per-account import marker. An atomic replacement
        // commits both lists and the marker together, so a deleted favourite cannot return.
        val imported = legacyFavouriteKeys(account).mapNotNull { key ->
            val name = key.substringBefore(':')
            val type = ContentType.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
            val id = key.substringAfter(':', "")
            if (validId(id)) LibraryRef(type, id) else null
        }
        if (imported.isEmpty()) return current
        current.copy(favorites = (current.favorites + imported).distinct()).also(::write)
    }

    private fun readFile(): Pair<Int, PersonalLibraryData> =
        DataInputStream(file.inputStream().buffered()).use { input ->
            val version = input.readInt()
            require(version in 1..VERSION)
            fun readCount() = input.readInt().also { require(it in 0..MAX_ENTRIES) }
            fun ref() = LibraryRef(ContentType.valueOf(input.readUTF()), checkedId(input.readUTF()))
            val favorites = List(readCount()) { ref() }
            val watchLater = List(readCount()) { ref() }
            val hidden = buildMap<LibraryRef, Long> { repeat(readCount()) { put(ref(), input.readLong()) } }
            val shows = buildMap {
                repeat(readCount()) {
                    val id = checkedId(input.readUTF())
                    val checkedAt = input.readLong()
                    val known = buildSet { repeat(readCount()) { add(checkedId(input.readUTF())) } }
                    val unread = buildSet { repeat(readCount()) { add(checkedId(input.readUTF())) } }
                    put(id, EpisodeBaseline(known, unread, checkedAt))
                }
            }
            require(input.read() == -1)
            version to PersonalLibraryData(favorites, watchLater, hidden, shows)
        }

    fun update(change: (PersonalLibraryData) -> PersonalLibraryData): PersonalLibraryData = synchronized(lock) {
        val old = read()
        val next = change(old)
        if (old != next) write(next)
        next
    }

    private fun write(next: PersonalLibraryData) {
        writePrivateData(file) { output ->
            fun count(size: Int) {
                require(size in 0..MAX_ENTRIES)
                output.writeInt(size)
            }
            fun ref(value: LibraryRef) {
                output.writeUTF(value.type.name)
                output.writeUTF(checkedId(value.id))
            }
            output.writeInt(VERSION)
            count(next.favorites.size)
            next.favorites.forEach(::ref)
            count(next.watchLater.size)
            next.watchLater.forEach(::ref)
            count(next.hidden.size)
            next.hidden.forEach { (key, time) -> ref(key); output.writeLong(time) }
            count(next.shows.size)
            next.shows.forEach { (id, baseline) ->
                output.writeUTF(checkedId(id))
                output.writeLong(baseline.checkedAt)
                count(baseline.known.size)
                baseline.known.forEach { output.writeUTF(checkedId(it)) }
                count(baseline.unread.size)
                baseline.unread.forEach { output.writeUTF(checkedId(it)) }
            }
        }
    }

    private companion object {
        const val VERSION = 2
        const val MAX_ENTRIES = 100_000
        val lock = Any()

        fun validId(value: String) = value.isNotBlank() && value.length <= 1024 && "://" !in value && '\u0000' !in value
        fun checkedId(value: String) = value.also { require(validId(it)) }
    }
}
