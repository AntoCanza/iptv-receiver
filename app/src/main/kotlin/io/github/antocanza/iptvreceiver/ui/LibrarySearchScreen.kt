package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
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
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    LaunchedEffect(model) {
        if (model.state.value.query.isEmpty()) field.requestFocus()
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = back) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) }
            BrowseSearchField(state.query, { grid.requestScrollToItem(0); model.search(it) },
                stringResource(R.string.search_everything), Modifier.weight(1f).focusRequester(field))
        }
        val colors = MaterialTheme.colorScheme
        val largeText = LocalDensity.current.fontScale > 1.4f
        LazyVerticalGrid(columns = GridCells.Adaptive(if (largeText) 440.dp else 304.dp),
            modifier = Modifier.fillMaxSize(), state = grid, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null, *ContentType.entries.toTypedArray()).forEach { type ->
                        item {
                            FilterChip(selected = state.filter == type, onClick = { model.select(type) },
                                modifier = Modifier.heightIn(min = 48.dp), shape = MaterialTheme.shapes.large,
                                label = { Text(type?.label() ?: stringResource(R.string.all_types)) },
                                leadingIcon = type?.let { { Icon(painterResource(it.symbol()), null, Modifier.size(18.dp)) } })
                        }
                    }
                }
            }
            if (state.busy) item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (state.failures.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        state.failures.forEach { (type, error) ->
                            Text(type.label() + " · " + error.localized(), color = colors.error)
                        }
                    }
                    TextButton(onClick = model::retry) { Text(stringResource(R.string.retry)) }
                }
            }
            if (!state.busy && state.query.isNotBlank() && state.failures.isEmpty() && state.matches.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.no_search_results), Modifier.padding(vertical = 12.dp), color = colors.onSurfaceVariant)
                }
            }
            items(state.matches, key = { "${it.type}:${it.id}" }) { item ->
                Card(onClick = { focus.clearFocus(); openItem(item) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp).heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CatalogArtwork(item, Modifier.width(if (item.type == ContentType.LIVE) 72.dp else 48.dp)
                            .clip(MaterialTheme.shapes.extraSmall))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(item.title.ifBlank { stringResource(R.string.untitled) },
                                style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(item.type.label(), item.metadata.year?.toString()).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                        Icon(painterResource(if (item.type == ContentType.LIVE) R.drawable.ic_play else R.drawable.ic_chevron_right),
                            null, Modifier.size(20.dp), tint = colors.primary)
                    }
                }
            }
        }
    }
}
