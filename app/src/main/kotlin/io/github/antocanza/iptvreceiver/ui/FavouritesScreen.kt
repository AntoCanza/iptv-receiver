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
import io.github.antocanza.iptvreceiver.data.Favourites
import io.github.antocanza.iptvreceiver.data.favouriteKey
import io.github.antocanza.iptvreceiver.data.favourites
import io.github.antocanza.iptvreceiver.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class FavouritesViewModel(
    private val repository: CatalogRepository,
    private val connection: ProviderConnection,
) : ViewModel() {
    private val mutable = MutableStateFlow(CatalogState())
    val state = mutable.asStateFlow()
    private var loadJob: Job? = null

    fun load(keys: Set<String>) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            mutable.value = CatalogState()
            mutable.value = try {
                val items = withContext(Dispatchers.Default) { repository.favourites(connection, keys) }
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
internal fun FavouriteButton(favourites: Favourites, item: CatalogItem, modifier: Modifier = Modifier) {
    val keys by favourites.keys.collectAsStateWithLifecycle()
    val saved = item.favouriteKey in keys
    ActionIcon(R.drawable.ic_star, stringResource(if (saved) R.string.remove_favourite else R.string.add_favourite),
        modifier, selected = saved) { favourites.toggle(item) }
}

@Composable
internal fun FavouritesScreen(repository: CatalogRepository, connection: ProviderConnection,
    favourites: Favourites, revision: Long, liveOnly: Boolean, open: (CatalogItem) -> Unit, playingId: String? = null) {
    val model: FavouritesViewModel = viewModel(key = "favourites:$revision", factory = viewModelFactory {
        initializer { FavouritesViewModel(repository, connection) }
    })
    val keys by favourites.keys.collectAsStateWithLifecycle()
    val selected = remember(keys, liveOnly) {
        if (liveOnly) keys.filterTo(linkedSetOf()) { it.startsWith("LIVE:") } else keys
    }
    val state by model.state.collectAsStateWithLifecycle()
    var loaded by remember(model) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(model, selected) {
        if (loaded?.containsAll(selected) != true) model.load(selected)
        loaded = selected
    }
    val visible = remember(state.items, selected) { state.items.filter { it.favouriteKey in selected } }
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
            itemsIndexed(visible, key = { _, item -> item.favouriteKey }) { index, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CatalogCard(item, row = true, visible = true, showType = !liveOnly, playing = item.id == playingId,
                        modifier = Modifier.weight(1f).tvInitialFocus(index == 0).tvFocus()) { open(item) }
                    FavouriteButton(favourites, item)
                }
            }
        }
    }
}
