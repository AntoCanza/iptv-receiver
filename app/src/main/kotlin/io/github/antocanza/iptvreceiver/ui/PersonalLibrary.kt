package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.ReceiverApplication
import io.github.antocanza.iptvreceiver.data.*
import io.github.antocanza.iptvreceiver.model.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

internal class PersonalLibrary(
    val state: LibraryState,
    val model: PersonalLibraryViewModel,
    val active: Boolean,
    val rememberLive: (List<CatalogItem>) -> Unit,
    val openItem: (CatalogItem) -> Unit,
    val play: (WatchTarget) -> Unit,
    val openEpisode: (WatchTarget) -> Unit,
    val refresh: () -> Unit,
) {
    fun select(item: CatalogItem, items: List<CatalogItem>) {
        if (item.type == ContentType.LIVE) rememberLive(items.filter { it.type == ContentType.LIVE })
    }
}

internal val LocalPersonalLibrary = compositionLocalOf<PersonalLibrary?> { null }

@Composable
internal fun ProvidePersonalLibrary(repository: CatalogRepository, session: Session, history: HistoryState, revision: Long,
    rememberLive: (List<CatalogItem>) -> Unit, openItem: (CatalogItem) -> Unit, play: (WatchTarget) -> Unit,
    openEpisode: (WatchTarget) -> Unit, active: Boolean, content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext as ReceiverApplication
    // A login or a parental policy change discards every resolved title, including cached alerts.
    val owner = remember(repository, session, revision) { ViewModelStore() }
    DisposableEffect(owner) { onDispose { owner.clear() } }
    val model = remember(owner) {
        ViewModelProvider.create(owner, viewModelFactory {
            initializer {
                PersonalLibraryViewModel(repository, session.connection,
                    PersonalLibraryStore(app.filesDir.resolve("personal-library"), session.connection, app::legacyFavouriteKeys),
                    app.playbackProgressStore)
            }
        })[PersonalLibraryViewModel::class]
    }
    val state = key(model) { model.state.collectAsStateWithLifecycle().value }
    val refresh = remember(model) { Channel<Unit>(Channel.CONFLATED) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle, history, active) {
        // A restored catalog or live preview can be opened before Home has ever been visible.
        if (!active || history.busy) model.loadSaved()
        else lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var manual = false
            while (isActive) {
                model.refresh(history, manual)
                manual = withTimeoutOrNull(15 * 60_000L) { refresh.receive() } != null
            }
        }
    }
    val library = PersonalLibrary(state, model, active, rememberLive, openItem, play, openEpisode) { refresh.trySend(Unit) }
    CompositionLocalProvider(LocalPersonalLibrary provides library, content = content)
    if (state.saveFailed) AlertDialog(onDismissRequest = model::dismissError,
        text = { Text(stringResource(R.string.library_save_failed)) },
        confirmButton = {
            TextButton(onClick = model::dismissError, modifier = Modifier.tvInitialFocus().tvFocus()) {
                Text(stringResource(R.string.dismiss))
            }
        })
}

private fun listAction(list: SavedList, saved: Boolean) = when (list) {
    SavedList.Favorites -> if (saved) R.string.library_remove_favorite else R.string.library_add_favorite
    SavedList.WatchLater -> if (saved) R.string.library_remove_watchlist else R.string.library_add_watchlist
}

@Composable
private fun SaveMenu(item: CatalogItem, episodes: List<Episode>?, close: () -> Unit) {
    val library = LocalPersonalLibrary.current ?: return
    AlertDialog(onDismissRequest = close, title = { Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SavedList.entries.forEach { list ->
                    val saved = item.libraryRef in library.state.data.items(list)
                    FilledTonalButton(onClick = { library.model.toggle(item, list, episodes); close() },
                        modifier = Modifier.fillMaxWidth().tvFocus().tvInitialFocus(list == SavedList.Favorites)) {
                        Text(stringResource(listAction(list, saved)))
                    }
                }
            }
        }, confirmButton = {
            TextButton(onClick = close, modifier = Modifier.tvFocus()) { Text(stringResource(R.string.cancel)) }
        })
}

@Composable
internal fun LibraryStar(item: CatalogItem, episodes: List<Episode>? = null) {
    val library = LocalPersonalLibrary.current ?: return
    var editing by remember(item.id, item.type) { mutableStateOf(false) }
    val saved = SavedList.entries.any { item.libraryRef in library.state.data.items(it) }
    val label = stringResource(R.string.library_options, item.title)
    FilledTonalIconButton(onClick = { editing = true }, modifier = Modifier.tvFocus()) {
        Icon(painterResource(R.drawable.ic_star), label,
            tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (editing) SaveMenu(item, episodes) { editing = false }
}

@Composable
internal fun Modifier.titleActions(open: () -> Unit, options: () -> Unit, label: String): Modifier =
    onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.keyCode != android.view.KeyEvent.KEYCODE_MENU) false
        else {
            if (key.action == android.view.KeyEvent.ACTION_UP) options()
            true
        }
    }.combinedClickable(role = Role.Button, onClick = open, onLongClick = options, onLongClickLabel = label)

/** Keep exactly one focusable target per TV grid cell. Touch also gets a visible star. */
@Composable
internal fun LibraryCard(item: CatalogItem, modifier: Modifier, open: () -> Unit, playing: Boolean = false,
    content: @Composable ColumnScope.() -> Unit) {
    val library = LocalPersonalLibrary.current
    var editing by remember(item.type, item.id) { mutableStateOf(false) }
    val label = stringResource(R.string.library_options, item.title)
    val star = library != null && SavedList.entries.any { item.libraryRef in library.state.data.items(it) }
    Box {
        Card(modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .titleActions(open, { editing = true }, label), shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor =
                if (playing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer),
            content = content)
        if (!LocalTv.current) Box(Modifier.align(Alignment.TopEnd)) { LibraryStar(item) }
        else if (star) Surface(modifier = Modifier.align(Alignment.TopEnd), color = MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.small) {
            Icon(painterResource(R.drawable.ic_star), stringResource(R.string.library_title),
                modifier = Modifier.padding(4.dp).size(18.dp))
        }
    }
    if (editing) SaveMenu(item, null) { editing = false }
}

private enum class LibraryPage(val title: Int, val list: SavedList?) {
    Favorites(R.string.library_favorites, SavedList.Favorites),
    WatchLater(R.string.library_watchlist, SavedList.WatchLater),
    News(R.string.library_news, null),
}

@Composable
internal fun MyLists(compact: Boolean = false, focus: Boolean = false, activate: () -> Unit = {}) {
    val library = LocalPersonalLibrary.current ?: return
    var showing by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(LibraryPage.Favorites) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val count = library.state.alerts.size
    val label = stringResource(R.string.library_title)
    val news = stringResource(R.string.library_news_count, count)
    fun show() {
        activate()
        page = if (count > 0) LibraryPage.News else LibraryPage.Favorites
        selected = 0
        showing = true
    }
    if (compact) {
        IconButton(onClick = ::show, modifier = Modifier.tvFocus().tvInitialFocus(focus)) {
            BadgedBox(badge = { if (count > 0) Badge { Text(count.toString()) } }) {
                Icon(painterResource(R.drawable.ic_star), if (count > 0) news else label)
            }
        }
    } else FilledTonalButton(onClick = ::show, modifier = Modifier.tvFocus().tvInitialFocus(focus).heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium) {
        Icon(painterResource(R.drawable.ic_star), null)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (count > 0) Text(news, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (showing && library.active) LibraryDialog(library, page, selected,
        change = { page = it; selected = 0 }, select = { selected = it }, close = { showing = false })
}

@Composable
private fun LibraryDialog(library: PersonalLibrary, page: LibraryPage, selected: Int,
    change: (LibraryPage) -> Unit, select: (Int) -> Unit, close: () -> Unit) {
    val state = library.state
    val list = page.list
    val titles = list?.let(state::items).orEmpty()
    val targets = if (list == null) state.alerts else titles.map { WatchTarget(it) }
    val start = selected.coerceIn(0, targets.lastIndex.coerceAtLeast(0))
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = start)
    LaunchedEffect(page, start, targets.size) {
        if (targets.isNotEmpty() && scroll.layoutInfo.visibleItemsInfo.none { it.index == start }) scroll.scrollToItem(start)
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.padding(12.dp).widthIn(max = 780.dp).fillMaxWidth().fillMaxHeight(0.92f),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.library_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (state.checking) CircularProgressIndicator(Modifier.size(22.dp))
                    IconButton(onClick = library.refresh, enabled = !state.checking, modifier = Modifier.tvFocus()) {
                        Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.library_check))
                    }
                    IconButton(onClick = close, modifier = Modifier.tvFocus()) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.dismiss))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LibraryPage.entries.forEach { tab ->
                        val label = if (tab == LibraryPage.News && state.alerts.isNotEmpty())
                            stringResource(R.string.library_news_count, state.alerts.size) else stringResource(tab.title)
                        FilterChip(selected = tab == page, onClick = { change(tab) },
                            label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.weight(1f).tvFocus().tvInitialFocus(tab == page && targets.isEmpty()))
                    }
                }
                if (state.loadFailed) Text(stringResource(R.string.library_failed), color = MaterialTheme.colorScheme.error)
                if (targets.isEmpty() && !state.checking) {
                    Text(stringResource(if (list == null) R.string.library_empty_news else R.string.library_empty))
                }
                LazyColumn(Modifier.weight(1f), state = scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(targets, key = { _, target -> target.key.joinToString("\u0000") }) { index, target ->
                        val item = target.item
                        val episode = target.episode
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Surface(onClick = {
                                select(index)
                                if (episode != null) library.openEpisode(target)
                                else {
                                    library.select(item, titles)
                                    library.openItem(item)
                                }
                            }, modifier = Modifier.weight(1f).tvFocus().tvInitialFocus(start == index),
                                shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(if (episode == null) item.type.label() else
                                        stringResource(R.string.season_number, episode.season) + " · " +
                                        stringResource(R.string.episode_number, episode.number, episode.title),
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
                                }
                            }
                            if (list != null) {
                                IconButton(onClick = { select(index - 1); library.model.swap(list, item, titles[index - 1]) },
                                    enabled = index > 0, modifier = Modifier.tvFocus()) {
                                    Icon(painterResource(R.drawable.ic_expand_less), stringResource(R.string.library_move_up))
                                }
                                IconButton(onClick = { select(index + 1); library.model.swap(list, item, titles[index + 1]) },
                                    enabled = index < titles.lastIndex, modifier = Modifier.tvFocus()) {
                                    Icon(painterResource(R.drawable.ic_expand_more), stringResource(R.string.library_move_down))
                                }
                                IconButton(onClick = { select(index); library.model.toggle(item, list) }, modifier = Modifier.tvFocus()) {
                                    Icon(painterResource(R.drawable.ic_close), stringResource(listAction(list, true)))
                                }
                            } else IconButton(onClick = { select(index); library.model.acknowledge(target) }, modifier = Modifier.tvFocus()) {
                                Icon(painterResource(R.drawable.ic_check_circle), stringResource(R.string.library_clear_news))
                            }
                        }
                    }
                }
                if (state.data.hidden.isNotEmpty()) TextButton(onClick = library.model::restoreHidden, modifier = Modifier.tvFocus()) {
                    Text(stringResource(R.string.library_restore))
                }
            }
        }
    }
}

@Composable
internal fun HideResume(entry: WatchHistoryEntry, close: () -> Unit) {
    val library = LocalPersonalLibrary.current ?: return
    AlertDialog(onDismissRequest = close, title = { Text(entry.target.item.title) },
        text = { Text(stringResource(R.string.library_hide_help)) },
        confirmButton = {
            TextButton(onClick = { library.model.hide(entry); close() }, modifier = Modifier.tvFocus().tvInitialFocus()) {
                Text(stringResource(R.string.library_hide))
            }
        }, dismissButton = {
            TextButton(onClick = close, modifier = Modifier.tvFocus()) { Text(stringResource(R.string.cancel)) }
        })
}
