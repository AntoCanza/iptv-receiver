package io.github.antocanza.iptvreceiver.data

import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.Category
import io.github.antocanza.iptvreceiver.model.ContentMetadata
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

internal data class CatalogChange(
    val account: String,
    val type: ContentType,
    val categoryId: String?,
    val categories: Boolean,
)

internal data class CatalogPage(
    val written: Long,
    val categories: List<Category> = emptyList(),
    val items: List<CatalogItem> = emptyList(),
)

/**
 * Sequential binary snapshots suit the provider's complete, ordered lists. Each category (or
 * whole catalog) is independently replaceable. Store only display metadata and classification,
 * never provider responses, media/artwork URLs, credentials or parental decisions.
 */
internal class CatalogSnapshots(private val directory: File) {
    private val pageLimit = 32L * 1024 * 1024
    private val diskLimit = 96L * 1024 * 1024
    private val rowLimit = 250_000

    private fun file(key: CatalogChange): File {
        val id = key.categoryId?.let { "category:$it" } ?: if (key.categories) "categories" else "all"
        val bytes = MessageDigest.getInstance("SHA-256").digest("${key.account}:${key.type}:$id".toByteArray())
        return directory.resolve(bytes.joinToString("") { "%02x".format(it) } + ".page")
    }

    private fun DataOutputStream.optional(value: String?) {
        writeBoolean(value != null)
        if (value != null) writeUTF(value)
    }

    private fun DataInputStream.optional(): String? = if (readBoolean()) readUTF() else null

    private fun DataOutputStream.writeItem(item: CatalogItem) {
        writeUTF(item.id)
        writeUTF(item.title)
        optional(item.categoryId)
        writeBoolean(item.isAdult)
        optional(item.extension)
        writeInt(item.catchupDays)
        writeLong(item.addedAtSeconds ?: -1)
        optional(item.programmeIdentity)
        val meta = item.metadata
        writeInt(meta.year ?: -1)
        writeDouble(meta.rating ?: Double.NaN)
        optional(meta.country)
        optional(meta.director)
        optional(meta.cast)
        writeLong(meta.durationSeconds ?: -1)
        writeInt(meta.genres.size)
        meta.genres.forEach { writeUTF(it) }
    }

    private fun DataInputStream.readItem(type: ContentType): CatalogItem {
        val id = readUTF()
        val title = readUTF()
        val category = optional()
        val isAdult = readBoolean()
        val extension = optional()
        val archive = readInt()
        val added = readLong().takeUnless { it == -1L }
        val programme = optional()
        val metadata = ContentMetadata(
            year = readInt().takeUnless { it == -1 },
            rating = readDouble().takeIf { it.isFinite() },
            country = optional(), director = optional(), cast = optional(),
            durationSeconds = readLong().takeUnless { it == -1L },
            genres = List(readInt().also { if (it !in 0..256) throw IOException() }) { readUTF() },
        )
        return CatalogItem(id, title, type, extension = extension, categoryId = category, isAdult = isAdult,
            catchupDays = archive, addedAtSeconds = added, metadata = metadata, programmeIdentity = programme)
    }

    fun read(key: CatalogChange): CatalogPage? {
        val file = file(key)
        if (file.length() !in 1..pageLimit) return null
        return try {
            val checksum = CRC32()
            DataInputStream(CheckedInputStream(file.inputStream().buffered(), checksum)).use { input ->
                if (input.readInt() != 1 || input.readUTF() != file.name) throw IOException()
                val written = input.readLong()
                val count = input.readInt()
                if (count !in 0..rowLimit) throw IOException()
                val page = if (key.categories) CatalogPage(written, categories = List(count) {
                    Category(input.readUTF(), input.readUTF(), input.optional(), input.readBoolean())
                }) else CatalogPage(written, items = List(count) { input.readItem(key.type) })
                val expected = checksum.value
                if (input.readLong() != expected || input.read() != -1) throw IOException()
                page
            }
        } catch (_: IOException) {
            file.delete()
            null
        }
    }

    private fun safe(value: String?, connection: ProviderConnection): Boolean {
        if (value == null) return true
        if (value.length > 16_000 || "://" in value || "password=" in value || "username=" in value) return false
        return (connection.username.length < 4 || connection.username !in value) &&
            (connection.password.length < 4 || connection.password !in value)
    }

    fun write(key: CatalogChange, page: CatalogPage, connection: ProviderConnection) {
        val rows = if (key.categories) page.categories.size else page.items.size
        if (rows > rowLimit || (!directory.isDirectory && !directory.mkdirs())) return
        val file = file(key)
        var temporary: File? = null
        try {
            val output = File.createTempFile("catalog-", ".partial", directory)
            temporary = output
            val checksum = CRC32()
            DataOutputStream(CheckedOutputStream(output.outputStream().buffered(), checksum)).use { stream ->
                stream.writeInt(1)
                stream.writeUTF(file.name)
                stream.writeLong(page.written)
                stream.writeInt(rows)
                for (category in page.categories) {
                    if (!safe(category.id, connection) || !safe(category.name, connection) ||
                        !safe(category.parentId, connection)) return
                    stream.writeUTF(category.id)
                    stream.writeUTF(category.name)
                    stream.optional(category.parentId)
                    stream.writeBoolean(category.isAdult)
                }
                for (item in page.items) {
                    val meta = item.metadata
                    if (!safe(item.id, connection) || !safe(item.title, connection) ||
                        !safe(item.categoryId, connection) || !safe(item.extension, connection) ||
                        !safe(item.programmeIdentity, connection) || !safe(meta.cast, connection) ||
                        !safe(meta.country, connection) || !safe(meta.director, connection) ||
                        meta.genres.size > 256 || meta.genres.any { !safe(it, connection) }) return
                    stream.writeItem(item)
                    if (stream.size() > pageLimit) return
                }
                stream.writeLong(checksum.value)
            }
            Files.move(output.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            val pages = directory.listFiles()?.filter { it.extension == "page" }?.sortedBy { it.lastModified() }.orEmpty()
            var bytes = pages.sumOf { it.length() }
            for (old in pages) {
                if (bytes <= diskLimit) break
                val size = old.length()
                if (old.delete()) bytes -= size
            }
        } catch (_: IOException) {
            // A full cache volume must never make the online catalog inaccessible.
        } finally {
            temporary?.delete()
        }
    }

    fun discard(key: CatalogChange) { file(key).delete() }
}
