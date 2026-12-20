package io.github.antocanza.iptvreceiver.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.model.ContentMetadata

@Composable
internal fun MetadataSummary(metadata: ContentMetadata, modifier: Modifier = Modifier, compact: Boolean = false) {
    val locale = LocalConfiguration.current.locales[0]
    val duration = metadata.durationSeconds.takeUnless { compact }
    if (metadata.year == null && metadata.rating == null && duration == null) return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        metadata.year?.let {
            Text(it.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        metadata.rating?.let { rating ->
            val value = String.format(locale, "%.1f", rating)
            val description = stringResource(R.string.metadata_rating, value)
            Row(Modifier.clearAndSetSemantics { contentDescription = description }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(R.drawable.ic_star), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        }
        duration?.let {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(painterResource(R.drawable.ic_clock), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                Text(stringResource(R.string.metadata_minutes, (it + 59) / 60), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun CatalogMetadata(metadata: ContentMetadata) {
    MetadataSummary(metadata, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), compact = true)
}

@Composable
internal fun CatalogRefinements(
    sort: CatalogSort,
    sorts: List<CatalogSort>,
    genre: String?,
    genres: List<String>,
    onSort: (CatalogSort) -> Unit,
    onGenre: (String?) -> Unit,
    resultCount: Int? = null,
) {
    var sorting by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    val sortLabel = sort.label()
    val genreLabel = genre ?: stringResource(R.string.catalog_all_genres)
    val count = resultCount?.let { stringResource(R.string.catalog_result_count, it) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 352.dp || LocalDensity.current.fontScale > 1.3f
        val maxButtonWidth = if (stacked) (maxWidth - 8.dp) / 2 else maxWidth * 0.34f
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (count != null && stacked) Text(count, style = MaterialTheme.typography.labelLarge)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (count != null && !stacked) Text(count, Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.widthIn(max = maxButtonWidth)) {
                    RefinementButton(R.drawable.ic_sort, sortLabel, stringResource(R.string.catalog_sort, sortLabel),
                        active = sort != CatalogSort.PROVIDER && sort != CatalogSort.RELEVANCE) { sorting = true }
                    DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
                        sorts.forEach { option ->
                            DropdownMenuItem(text = { Text(option.label()) }, onClick = { sorting = false; onSort(option) },
                                trailingIcon = { RadioButton(selected = sort == option, onClick = null) },
                                modifier = Modifier.tvFocus().tvInitialFocus(sort == option).semantics { selected = sort == option })
                        }
                    }
                }
                if (genres.isNotEmpty()) Box(Modifier.widthIn(max = maxButtonWidth)) {
                    RefinementButton(R.drawable.ic_filter, genreLabel, stringResource(R.string.catalog_genre_filter, genreLabel),
                        active = genre != null) { filtering = true }
                    DropdownMenu(expanded = filtering, onDismissRequest = { filtering = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.catalog_all_genres)) },
                            onClick = { filtering = false; onGenre(null) },
                            trailingIcon = { RadioButton(selected = genre == null, onClick = null) },
                            modifier = Modifier.tvFocus().tvInitialFocus(genre == null).semantics { selected = genre == null })
                        genres.forEach { option ->
                            DropdownMenuItem(text = { Text(option) }, onClick = { filtering = false; onGenre(option) },
                                trailingIcon = { RadioButton(selected = genre == option, onClick = null) },
                                modifier = Modifier.tvFocus().tvInitialFocus(genre == option).semantics { selected = genre == option })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RefinementButton(@DrawableRes icon: Int, label: String, description: String, active: Boolean, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, shape = MaterialTheme.shapes.medium,
        color = if (active) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
        modifier = Modifier.tvFocus().semantics { contentDescription = description }) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp))
            Text(label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CatalogSort.label(): String = stringResource(when (this) {
    CatalogSort.RELEVANCE -> R.string.catalog_sort_relevance
    CatalogSort.PROVIDER -> R.string.catalog_sort_provider
    CatalogSort.TITLE -> R.string.catalog_sort_title
    CatalogSort.NEWEST -> R.string.catalog_sort_newest
    CatalogSort.RATING -> R.string.catalog_sort_rating
})
