package io.github.antocanza.iptvreceiver.data

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException

internal val CatalogItem.favouriteKey get() = "${type.name}:$id"

internal suspend fun CatalogRepository.favourites(connection: ProviderConnection, keys: Set<String>): List<CatalogItem> {
    val found = mutableMapOf<String, CatalogItem>()
    for (type in ContentType.entries) {
        val prefix = "${type.name}:"
        val ids = keys.mapNotNullTo(mutableSetOf()) { key -> key.takeIf { it.startsWith(prefix) }?.removePrefix(prefix) }
        if (ids.isEmpty()) continue
        val matches = if (this is ParentalCatalogRepository) savedItems(connection, type, ids)
            else items(connection, type, null).filter { it.id in ids }
        for (item in matches) found[item.favouriteKey] = item
    }
    return keys.mapNotNull(found::get)
}

/** Only ordered, typed identifiers live on disk. Labels and playback rights always come from the catalog. */
internal class Favourites(private val settings: SharedPreferences, connection: ProviderConnection) {
    private val account = accountKey(connection)
    private val selected = MutableStateFlow(try {
        val saved = JSONArray(settings.getString(account, "[]") ?: "[]")
        List(saved.length()) { saved.getString(it) }.toSet()
    } catch (_: JSONException) {
        emptySet()
    })
    val keys = selected.asStateFlow()

    fun toggle(item: CatalogItem) {
        val current = selected.value
        val id = item.favouriteKey
        val updated = if (id in current) current - id else current + id
        settings.edit { putString(account, JSONArray(updated).toString()) }
        selected.value = updated
    }
}
