package io.github.antocanza.iptvreceiver.data

import android.content.SharedPreferences
import androidx.core.content.edit
import java.security.MessageDigest
import java.util.Locale

private val languageTag = Regex("[A-Za-z]{2,3}([_-][A-Za-z0-9]{2,8}){0,2}")
internal const val SUBTITLES_OFF = "!"

/** Never save a provider's track label, group number or URL. Group numbers change between episodes. */
internal fun trackLanguage(value: String?): String? {
    val tag = value?.trim()?.takeIf(languageTag::matches)?.replace('_', '-') ?: return null
    val base = tag.substringBefore('-').lowercase(Locale.ROOT)
    if (base in setOf("und", "zxx", "mul", "mis")) return null
    return Locale.forLanguageTag(tag).toLanguageTag().takeUnless { it == "und" }
}

internal class TrackPreferences(
    account: String,
    seriesId: String?,
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
) {
    constructor(settings: SharedPreferences, account: String, seriesId: String?) : this(
        account, seriesId, { key -> settings.getString(key, null) },
        { key, value -> settings.edit { putString(key, value) } },
    )

    // Both the online account key and a downloaded file's owner are already account hashes.
    private val general = "tracks.v1.$account"
    private val series = seriesId?.takeIf { it.isNotBlank() }?.let {
        val digest = MessageDigest.getInstance("SHA-256").digest(it.toByteArray())
        general + ".series." + digest.joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }
    val forSeries get() = series != null

    fun preference(subtitles: Boolean): String? {
        val suffix = if (subtitles) ".text" else ".audio"
        val value = series?.let { read(it + suffix) } ?: read(general + suffix)
        return if (subtitles && value == SUBTITLES_OFF) SUBTITLES_OFF else trackLanguage(value)
    }

    fun select(subtitles: Boolean, disabled: Boolean, automatic: Boolean, language: String?) {
        val value = when {
            subtitles && disabled -> SUBTITLES_OFF
            automatic -> null
            else -> trackLanguage(language) ?: return // A manual, unlabelled track stays local to this stream.
        }
        write((series ?: general) + if (subtitles) ".text" else ".audio", value)
    }
}
