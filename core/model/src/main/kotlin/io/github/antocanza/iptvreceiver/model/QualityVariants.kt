package io.github.antocanza.iptvreceiver.model

import java.util.Locale

/** Variants keep their genuine provider IDs. Only the displayed list is collapsed. */
data class QualityRows<T>(val rows: List<T>, val alternatives: Map<String, List<T>>)

data class EpisodeEdition(val parent: CatalogItem, val episode: Episode)

private val resolution = Regex(
    """(?i)(?<![\p{L}\d])(?:(?:full|ultra)[ ._-]*hd|fhd|uhd|4k|2160p?|1080[pi]?|720p?|576[pi]|480[pi]|hd|sd)(?![\p{L}\d])""",
)
private val encoding = Regex("""(?i)(?<![\p{L}\d])(?:avc|hevc|[xh]\.?26[45]|av1)(?![\p{L}\d])""")
private val spaces = Regex("""\s+""")
private val emptyBrackets = Regex("""\[\s*\]|\(\s*\)|\{\s*\}""")

private data class Label(val title: String, val height: Int, val codec: String?)

private fun label(title: String, inherited: Label? = null): Label {
    val tag = resolution.find(title)
    val marker = tag?.value?.lowercase(Locale.ROOT)
    val pixels = when (marker) {
        null -> inherited?.height ?: 0
        "sd", "480p", "480i", "576p", "576i" -> 576
        "hd", "720", "720p" -> 720
        "4k", "uhd", "2160", "2160p" -> 2160
        else -> if (marker.startsWith("ultra")) 2160 else 1080
    }
    val codec = when (encoding.find(title)?.value?.lowercase(Locale.ROOT)?.replace(".", "")) {
        "avc", "h264", "x264" -> "video/avc"
        "hevc", "h265", "x265" -> "video/hevc"
        "av1" -> "video/av01"
        else -> inherited?.codec
    }
    // Preserve language, territory, edition, year, HDR, +1 and other programming qualifiers.
    val cleaned = if (tag == null && codec == null) title else {
        val plain = encoding.replace(resolution.replace(title, " "), " ")
        emptyBrackets.replace(plain, " ").trim { it.isWhitespace() || it in "|-_.:" }
    }
    return Label(spaces.replace(cleaned.trim(), " ").lowercase(Locale.ROOT), pixels, codec)
}

/** A conservative match is preferable to silently replacing one programme with another. */
private data class Identity(
    val title: String,
    val type: ContentType,
    val category: String?,
    val year: Int?,
    val country: String?,
    val director: String?,
    val programme: String?,
    val season: Int? = null,
    val number: Int? = null,
)

// Some providers separate UHD and HD into different sections. Cross that boundary
// only with a common external programme ID, in addition to the same edition and title.
private fun identity(item: CatalogItem, name: String) = Identity(name, item.type,
    item.categoryId.takeIf { item.programmeIdentity.isNullOrBlank() },
    item.metadata.year, item.metadata.country, item.metadata.director, item.programmeIdentity)

private data class Candidate<T>(val row: T, val label: Label)

private fun <T> grouped(
    rows: List<T>,
    id: (T) -> String,
    support: (Int, String?) -> Boolean,
    describe: (T) -> Pair<Identity, Label>,
): QualityRows<T> {
    if (rows.size < 2) return QualityRows(rows, emptyMap())
    val groups = linkedMapOf<Identity, MutableList<Candidate<T>>>()
    for (row in rows) {
        val (key, label) = describe(row)
        if (key.title.isEmpty() || (key.number != null && key.number <= 0)) continue
        groups.getOrPut(key) { mutableListOf() }.add(Candidate(row, label))
    }
    val variants = mutableMapOf<String, List<T>>()
    for (group in groups.values) {
        if (group.size < 2 || group.none { it.label.height > 0 }) continue
        // Two unlabelled rows are ambiguous even if a tagged counterpart also exists.
        if (group.count { it.label.height == 0 } > 1) continue
        val choices = group.sortedByDescending {
            val label = it.label
            when {
                label.height == 0 -> 0
                support(label.height, label.codec) -> label.height
                else -> -label.height
            }
        }.map { it.row }
        choices.forEach { variants[id(it)] = choices }
    }
    if (variants.isEmpty()) return QualityRows(rows, emptyMap())
    val seen = hashSetOf<String>()
    val displayed = rows.mapNotNull { row ->
        val best = variants[id(row)]?.firstOrNull()
        if (best == null) row else best.takeIf { seen.add(id(it)) }
    }
    return QualityRows(displayed, variants)
}

fun groupCatalogVariants(
    rows: List<CatalogItem>,
    support: (Int, String?) -> Boolean,
): QualityRows<CatalogItem> = grouped(rows, CatalogItem::id, support) { item ->
    val label = label(item.title)
    identity(item, label.title) to label
}

fun groupEpisodeVariants(
    editions: List<EpisodeEdition>,
    support: (Int, String?) -> Boolean,
): QualityRows<EpisodeEdition> {
    val parents = mutableMapOf<String, Label>()
    return grouped(editions, { it.episode.id }, support) { (parent, episode) ->
        val inherited = parents.getOrPut(parent.id) { label(parent.title) }
        val label = label(episode.title, inherited)
        identity(parent, label.title).copy(season = episode.season, number = episode.number) to label
    }
}
