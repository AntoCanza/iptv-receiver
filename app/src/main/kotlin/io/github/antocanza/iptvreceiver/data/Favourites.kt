package io.github.antocanza.iptvreceiver.data

import android.content.Context
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import org.json.JSONArray
import org.json.JSONException

/** Read the old, account-scoped preference without changing it, even on an interrupted import. */
internal fun Context.legacyFavouriteKeys(account: String): List<String> {
    val raw = getSharedPreferences("favourites", Context.MODE_PRIVATE).getString(account, null) ?: return emptyList()
    val saved = try {
        JSONArray(raw)
    } catch (_: JSONException) {
        return emptyList()
    }
    return (0 until saved.length()).mapNotNull { saved.opt(it) as? String }
}

/** Resolve stored IDs in their original order, including older IDs now grouped under another quality. */
internal suspend fun CatalogRepository.resolveLibraryItems(
    connection: ProviderConnection,
    keys: Collection<LibraryRef>,
): List<CatalogItem> {
    val found = mutableMapOf<LibraryRef, CatalogItem>()
    for ((type, refs) in keys.groupBy { it.type }) {
        val ids = refs.mapTo(linkedSetOf()) { it.id }
        val matches = if (this is ParentalCatalogRepository) savedItems(connection, type, ids)
            else items(connection, type, null).filter { it.id in ids }
        matches.associateByTo(found) { it.libraryRef }
    }
    return keys.mapNotNull(found::get)
}
