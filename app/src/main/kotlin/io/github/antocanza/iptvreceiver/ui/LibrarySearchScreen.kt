package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentType

@Composable
internal fun LibrarySearchScreen(model: LibrarySearchViewModel, back: () -> Unit, openItem: (CatalogItem) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val library = LocalPersonalLibrary.current
    fun openTitle(item: CatalogItem) {
        library?.select(item, state.matches)
        openItem(item)
    }
    val focus = LocalFocusManager.current
    val tv = LocalTv.current
    val field = remember { FocusRequester() }
    val selectedType = remember { FocusRequester() }
    val grid = rememberSaveable(state.query, state.filter, saver = LazyGridState.Saver) { LazyGridState() }
    if (!tv) LaunchedEffect(model) {
        if (model.state.value.query.isEmpty()) field.requestFocus()
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = back, modifier = Modifier.tvFocus()) {
                Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
            }
            BrowseSearchField(state.query, model::search, stringResource(R.string.search_everything),
                Modifier.weight(1f).then(if (tv) Modifier.focusProperties { down = selectedType } else Modifier.focusRequester(field)),
                startEditing = state.query.isEmpty())
        }
        val colors = MaterialTheme.colorScheme
        val largeText = LocalDensity.current.fontScale > 1.4f
        val filters: @Composable (Modifier) -> Unit = { modifier ->
            val types = listOf(null, *ContentType.entries.toTypedArray())
            val chip: @Composable (ContentType?) -> Unit = { type ->
                val selected = state.filter == type
                val target = if (tv && selected) Modifier.focusRequester(selectedType) else Modifier
                FilterChip(selected = selected, onClick = { model.select(type) },
                    modifier = target.heightIn(min = 48.dp).tvFocus(), shape = MaterialTheme.shapes.large,
                    label = { Text(type?.label() ?: stringResource(R.string.all_types)) },
                    leadingIcon = type?.let { { Icon(painterResource(it.symbol()), null, Modifier.size(18.dp)) } })
            }
            if (tv) Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                types.forEach { chip(it) }
            } else LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                types.forEach { type -> item { chip(type) } }
            }
        }
        val errors: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    state.failures.forEach { (type, error) ->
                        Text(type.label() + " · " + error.localized(), color = colors.error)
                    }
                }
                TextButton(onClick = model::retry, modifier = Modifier.tvFocus()) { Text(stringResource(R.string.retry)) }
            }
        }
        val noMatches = !state.busy && state.query.isNotBlank() && state.failures.isEmpty() && state.matches.isEmpty()
        val empty: @Composable () -> Unit = {
            Text(stringResource(R.string.no_search_results), Modifier.padding(vertical = 12.dp), color = colors.onSurfaceVariant)
        }
        if (tv) {
            TvCatalogGrid(grid, if (largeText) 1 else 2, state.matches.size,
                hasTitles = state.matches.isNotEmpty(),
                keyAt = { index -> state.matches[index].let { "${it.type}:${it.id}" } },
                tools = { enterResults ->
                    filters(if (state.failures.isEmpty()) enterResults else Modifier)
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (state.failures.isNotEmpty()) Box(enterResults) { errors() }
                    if (noMatches) empty()
                }) { index, modifier, visible ->
                val item = state.matches[index]
                LibrarySearchCard(item, modifier, visible) { openTitle(item) }
            }
            return@Column
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(if (largeText) 440.dp else 304.dp),
            modifier = Modifier.fillMaxSize(), state = grid, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { filters(Modifier) }
            if (state.busy) item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (state.failures.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { errors() }
            if (noMatches) item(span = { GridItemSpan(maxLineSpan) }) { empty() }
            items(state.matches, key = { "${it.type}:${it.id}" }) { item ->
                LibrarySearchCard(item, Modifier, true) { focus.clearFocus(); openTitle(item) }
            }
        }
    }
}

@Composable
private fun LibrarySearchCard(item: CatalogItem, modifier: Modifier, visible: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    LibraryCard(item, modifier, open) {
        Row(Modifier.padding(12.dp).heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CatalogArtwork(item, Modifier.width(if (item.type == ContentType.LIVE) 72.dp else 48.dp)
                .clip(MaterialTheme.shapes.extraSmall), visible)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title.ifBlank { stringResource(R.string.untitled) },
                    style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(item.type.label(), item.metadata.year?.toString()).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (LocalTv.current) Icon(painterResource(if (item.type == ContentType.LIVE) R.drawable.ic_play else R.drawable.ic_chevron_right),
                null, Modifier.size(20.dp), tint = colors.primary)
            else Spacer(Modifier.width(32.dp))
        }
    }
}
