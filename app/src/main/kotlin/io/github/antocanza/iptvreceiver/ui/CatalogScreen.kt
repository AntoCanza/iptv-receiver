package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.Category
import io.github.antocanza.iptvreceiver.model.ContentType
import java.util.Locale

@Composable
internal fun CatalogScreen(state: CatalogState, type: ContentType, retry: () -> Unit,
    queryChanged: (String) -> Unit, showAll: (Boolean) -> Unit, retryItems: () -> Unit,
    openCategory: (String) -> Unit, openItem: (CatalogItem) -> Unit,
    playingId: String? = null, highlight: ((CatalogItem?) -> Unit)? = null, parent: (() -> Unit)? = null) {
    val query = state.query.trim()
    // Typing at the root searches across titles. Switching to Categories keeps that same search.
    var searchCategories by rememberSaveable { mutableStateOf(false) }
    val allItemsVisible = state.canBrowseAll && if (query.isBlank()) state.showAll else !searchCategories
    var sortName by rememberSaveable { mutableStateOf(CatalogSort.PROVIDER.name) }
    var explicitSort by rememberSaveable { mutableStateOf(false) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    val sort = if (query.isNotBlank() && !explicitSort) CatalogSort.RELEVANCE
        else CatalogSort.valueOf(sortName).takeUnless { it == CatalogSort.RELEVANCE && query.isBlank() } ?: CatalogSort.PROVIDER
    val gridState = rememberSaveable(query, allItemsVisible, sort.name, genre, saver = LazyGridState.Saver) { LazyGridState() }
    if (state.busy) { Loading(); return }
    state.error?.let { ErrorState(it, retry); return }
    val categories = remember(state.categories, query, allItemsVisible) {
        if (allItemsVisible) emptyList() else state.categories.filter { it.name.contains(query, true) }
    }
    val catalogItems = if (state.canBrowseAll && !allItemsVisible) emptyList() else state.items
    val genres = remember(catalogItems) { catalogItems.flatMap { it.metadata.genres }.distinctBy { it.lowercase(Locale.ROOT) }.sorted() }
    val selectedGenre = genre?.takeIf { it in genres }
    val sorts = remember(catalogItems, query.isNotBlank()) {
        listOfNotNull(CatalogSort.RELEVANCE.takeIf { query.isNotBlank() }, CatalogSort.PROVIDER, CatalogSort.TITLE,
            CatalogSort.NEWEST.takeIf { catalogItems.any { it.addedAtSeconds != null } },
            CatalogSort.RATING.takeIf { catalogItems.any { it.metadata.rating != null } })
    }
    val titles = remember(catalogItems, sort, query, selectedGenre) {
        val matches = if (query.isBlank() && selectedGenre == null) catalogItems else catalogItems.filter { it.matchesCatalog(query, selectedGenre) }
        sortCatalog(matches, sort, query)
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val library = LocalPersonalLibrary.current
    fun openTitle(item: CatalogItem) {
        library?.select(item, titles)
        openItem(item)
    }
    val focus = LocalFocusManager.current
    val tv = LocalTv.current
    val searchButton = remember { FocusRequester() }
    fun finishSearch() {
        keyboard?.hide()
        if (!tv) focus.clearFocus()
    }
    fun updateSearch(value: String) {
        if (value.isBlank() && searchCategories) {
            searchCategories = false
            showAll(false)
        } else queryChanged(value)
    }
    val searchLabel = stringResource(when {
        !state.canBrowseAll -> R.string.search
        searchCategories -> R.string.parental_search_categories
        type == ContentType.LIVE -> R.string.search_all_channels
        type == ContentType.SERIES -> R.string.search_all_series
        else -> R.string.search_all_movies
    })
    val allLabel = stringResource(when (type) {
        ContentType.LIVE -> R.string.all_channels
        ContentType.SERIES -> R.string.all_series
        ContentType.MOVIE -> R.string.all_movies
    })
    val tabs: @Composable (Modifier) -> Unit = { modifier ->
        BrowseTabs(stringResource(R.string.catalog_categories), allLabel, allItemsVisible, modifier,
            firstDescription = stringResource(R.string.browse_categories)) { all ->
            finishSearch()
            if (query.isBlank()) showAll(all) else searchCategories = !all
        }
    }
    val refinements: @Composable () -> Unit = {
        CatalogRefinements(sort, sorts, selectedGenre, genres, resultCount = titles.size,
            onSort = { finishSearch(); explicitSort = true; sortName = it.name },
            onGenre = { finishSearch(); genre = it })
    }
    val retryContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.itemsError?.let { Text(it.localized(), color = MaterialTheme.colorScheme.error) }
            Button(onClick = retryItems, modifier = Modifier.tvFocus()) { Text(stringResource(R.string.retry)) }
        }
    }
    val empty = categories.isEmpty() && titles.isEmpty() && !(allItemsVisible && (state.itemsBusy || state.itemsError != null))
    val emptyContent: @Composable () -> Unit = {
        val filtered = query.isNotBlank() || selectedGenre != null
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PreferenceIcon(if (filtered) R.drawable.ic_search else R.drawable.ic_folder)
            Text(if (searchCategories) stringResource(R.string.catalog_result_count, 0) else
                stringResource(if (filtered) R.string.no_search_results else R.string.empty_category),
                textAlign = TextAlign.Center)
            if (filtered) FilledTonalButton(onClick = {
                finishSearch()
                if (tv) searchButton.requestFocus()
                genre = null
                updateSearch("")
            },
                modifier = Modifier.tvFocus()) {
                Text(stringResource(R.string.clear_search))
            }
        }
    }
    val density = LocalDensity.current
    val shortWindow = with(density) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
    val largeText = density.fontScale > 1.4f
    if (tv) {
        // Mixed subcategories and titles share a uniform row grid. Poster-only lists can fit
        // more columns and still have a predictable vertical neighbour for every remote press.
        val rows = categories.isNotEmpty() || type == ContentType.LIVE || shortWindow || largeText
        val columns = when {
            playingId != null -> 1
            highlight != null -> 2
            rows -> if (largeText || shortWindow) 2 else 3
            density.fontScale > 1.15f -> 5
            else -> 6
        }
        TvCatalogGrid(gridState, columns, categories.size + titles.size, allowSideExit = playingId != null, parent = parent,
            hasTitles = titles.isNotEmpty(),
            keyAt = { index ->
                if (index < categories.size) "category:${categories[index].id}"
                else "item:${titles[index - categories.size].id}"
            },
            tools = { enterResults ->
                val secondRow = state.canBrowseAll && catalogItems.isNotEmpty()
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).then(if (secondRow) Modifier else enterResults),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    BrowseSearchField(state.query, ::updateSearch, searchLabel,
                        Modifier.weight(1f).focusRequester(searchButton).then(if (secondRow) enterResults else Modifier))
                    if (state.canBrowseAll) tabs(Modifier.weight(1f))
                    else if (catalogItems.isNotEmpty()) Box(Modifier.weight(1.5f)) { refinements() }
                }
                if (secondRow) Box(enterResults) { refinements() }
                if (allItemsVisible && state.itemsBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (allItemsVisible && state.itemsError != null) retryContent()
                if (empty) emptyContent()
            }) { index, modifier, visible ->
            if (index < categories.size) {
                val category = categories[index]
                CategoryCard(category, modifier.onFocusChanged { if (it.isFocused) highlight?.invoke(null) }) { openCategory(category.id) }
            } else {
                val item = titles[index - categories.size]
                CatalogCard(item, rows, visible, modifier.onFocusChanged {
                    if (it.isFocused) highlight?.invoke(item)
                }, playing = item.id == playingId) { openTitle(item) }
            }
        }
        return
    }
    val visibleKeys by remember(gridState) { derivedStateOf {
        gridState.layoutInfo.visibleItemsInfo.filter {
            it.offset.y < gridState.layoutInfo.viewportEndOffset && it.offset.y + it.size.height > gridState.layoutInfo.viewportStartOffset
        }.mapTo(mutableSetOf()) { it.key }
    } }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val wide = maxWidth >= 740.dp && !largeText
        val inset = if (wide) 20.dp else 12.dp
        val inlineSearch = shortWindow || largeText
        val categoriesOnly = titles.isEmpty() && categories.isNotEmpty()
        val rows = type == ContentType.LIVE || shortWindow || largeText || maxWidth < 320.dp
        val columns = when {
            categoriesOnly -> GridCells.Adaptive(if (largeText) 340.dp else 252.dp)
            rows -> GridCells.Adaptive(if (largeText) 370.dp else 290.dp)
            else -> GridCells.Adaptive(if (density.fontScale > 1.15f) 155.dp else 132.dp)
        }
        val header: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BrowseSearchField(state.query, ::updateSearch, searchLabel, Modifier.weight(1f))
                if (wide && state.canBrowseAll) tabs(Modifier.weight(0.9f))
            }
        }
        Column(Modifier.fillMaxSize()) {
            // Keep search in reach during long scrolls. Short windows and large text need the full viewport.
            if (!inlineSearch) Box(Modifier.padding(horizontal = inset, vertical = 4.dp)) { header() }
            LazyVerticalGrid(columns = columns, state = gridState, modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = inset, end = inset, top = 8.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (inlineSearch) item(key = "search", span = { GridItemSpan(maxLineSpan) }) { header() }
                if (!wide && state.canBrowseAll) item(key = "scope", span = { GridItemSpan(maxLineSpan) }) {
                    tabs(Modifier.fillMaxWidth())
                }
                if (allItemsVisible && state.itemsBusy) item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (allItemsVisible && state.itemsError != null) item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                    retryContent()
                }
                items(categories, key = { "category:${it.id}" }, contentType = { "category" },
                    span = { GridItemSpan(if (categoriesOnly || rows) 1 else minOf(2, maxLineSpan)) }) { category ->
                    CategoryCard(category) { finishSearch(); openCategory(category.id) }
                }
                if (catalogItems.isNotEmpty()) item(key = "refinements", span = { GridItemSpan(maxLineSpan) }) {
                    refinements()
                }
                items(titles, key = { "item:${it.id}" }, contentType = { "title" }) { item ->
                    CatalogCard(item, rows, visible = "item:${item.id}" in visibleKeys,
                        playing = item.id == playingId) { finishSearch(); openTitle(item) }
                }
                if (empty) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) { emptyContent() }
            }
        }
    }
}

@Composable
internal fun BrowseSearchField(query: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    startEditing: Boolean = false) {
    if (LocalTv.current) {
        TvCatalogSearch(query, onChange, label, modifier, startEditing)
        return
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    OutlinedTextField(query, onChange, modifier, shape = MaterialTheme.shapes.medium,
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, tint = MaterialTheme.colorScheme.primary) },
        trailingIcon = if (query.isNotEmpty()) {
            { ActionIcon(R.drawable.ic_close, stringResource(R.string.clear_search)) { onChange("") } }
        } else null,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focus.clearFocus() }))
}

@Composable
internal fun BrowseTabs(first: String, second: String, secondSelected: Boolean, modifier: Modifier = Modifier,
    firstDescription: String? = null, select: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.height(IntrinsicSize.Min).selectableGroup().background(colors.surfaceContainer, MaterialTheme.shapes.large)
        .padding(4.dp)) {
        listOf(first, second).forEachIndexed { index, label ->
            val selected = secondSelected == (index == 1)
            Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).tvFocus().clip(MaterialTheme.shapes.medium)
                .background(if (selected) colors.primaryContainer else colors.surfaceContainer)
                .selectable(selected, role = Role.Tab) { select(index == 1) }
                .semantics { if (index == 0 && firstDescription != null) contentDescription = firstDescription }
                .padding(horizontal = 8.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CategoryCard(category: Category, modifier: Modifier = Modifier, open: () -> Unit) {
    Card(onClick = open, modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PreferenceIcon(R.drawable.ic_folder)
            Text(category.name.ifBlank { stringResource(R.string.unnamed_category) }, Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.secondary)
        }
    }
}

@Composable
internal fun CatalogCard(item: CatalogItem, row: Boolean, visible: Boolean, modifier: Modifier = Modifier,
    playing: Boolean = false, showType: Boolean = false, open: () -> Unit) {
    val title = item.title.ifBlank { stringResource(R.string.untitled) }
    LibraryCard(item, modifier, open, playing = playing) {
        if (row) Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val live = item.type == ContentType.LIVE
            CatalogArtwork(item, Modifier.width(if (live) 76.dp else 54.dp).clip(MaterialTheme.shapes.small), visible)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showType) Text(item.type.label(), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!live) MetadataSummary(item.metadata, compact = true)
            }
            if (playing) Icon(painterResource(R.drawable.ic_live_tv), stringResource(R.string.live_tv),
                Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            else if (LocalTv.current) Icon(painterResource(R.drawable.ic_chevron_right), null,
                Modifier.size(20.dp), tint = MaterialTheme.colorScheme.secondary)
            if (!LocalTv.current) Spacer(Modifier.width(32.dp))
        } else {
            CatalogArtwork(item, visible = visible)
            Text(title, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            CatalogMetadata(item.metadata)
        }
    }
}
