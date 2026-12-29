package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.LibraryRef
import io.github.antocanza.iptvreceiver.data.SavedList
import io.github.antocanza.iptvreceiver.data.accountKey
import io.github.antocanza.iptvreceiver.data.libraryRef
import io.github.antocanza.iptvreceiver.data.resolveLibraryItems
import io.github.antocanza.iptvreceiver.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only resolves the active live filter. PersonalLibraryViewModel owns membership and ordering. */
internal class LiveFavouritesViewModel(
    private val repository: CatalogRepository,
    private val connection: ProviderConnection,
) : ViewModel() {
    private val mutable = MutableStateFlow(CatalogState())
    val state = mutable.asStateFlow()
    private var loadJob: Job? = null

    fun load(keys: List<LibraryRef>) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            mutable.value = CatalogState()
            mutable.value = try {
                val items = withContext(Dispatchers.Default) { repository.resolveLibraryItems(connection, keys) }
                CatalogState(busy = false, items = items)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                CatalogState(busy = false, error = safeMessage(error))
            }
        }
    }
}

@Composable
internal fun FavouriteButton(item: CatalogItem, modifier: Modifier = Modifier) {
    val library = LocalPersonalLibrary.current ?: return
    val saved = item.libraryRef in library.state.data.favorites
    ActionIcon(R.drawable.ic_star, stringResource(if (saved) R.string.remove_favourite else R.string.add_favourite),
        modifier, selected = saved) { library.model.toggle(item, SavedList.Favorites) }
}

@Composable
internal fun LiveFavourites(repository: CatalogRepository, connection: ProviderConnection, revision: Long,
    tune: (CatalogItem, List<CatalogItem>) -> Unit, playingId: String? = null) {
    val library = LocalPersonalLibrary.current ?: return
    if (!library.state.loaded) {
        if (library.state.loadFailed) Text(stringResource(R.string.library_failed)) else Loading()
        return
    }
    val account = remember(connection) { accountKey(connection) }
    val model: LiveFavouritesViewModel = viewModel(key = "favourites:$account:$revision", factory = viewModelFactory {
        initializer { LiveFavouritesViewModel(repository, connection) }
    })
    val keys = library.state.data.favorites
    val selected = remember(keys) { keys.filter { it.type == ContentType.LIVE } }
    val state = key(model) { model.state.collectAsStateWithLifecycle().value }
    var loaded by remember(model) { mutableStateOf<Set<LibraryRef>?>(null) }
    LaunchedEffect(model, selected) {
        if (loaded?.containsAll(selected) != true) model.load(selected)
        loaded = selected.toSet()
    }
    val visible = remember(state.items, selected) {
        val channels = state.items.associateBy { it.libraryRef }
        selected.mapNotNull(channels::get)
    }
    when {
        state.busy -> Loading()
        state.error != null -> ErrorState(checkNotNull(state.error)) { model.load(selected) }
        visible.isEmpty() -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.no_favourites), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.favourite_help))
        }
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(visible, key = { _, item -> item.id }) { index, item ->
                CatalogCard(item, row = true, visible = true, playing = item.id == playingId,
                    modifier = Modifier.tvInitialFocus(index == 0).tvFocus()) { tune(item, visible) }
            }
        }
    }
}
