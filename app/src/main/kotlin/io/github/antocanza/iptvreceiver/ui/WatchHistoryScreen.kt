package io.github.antocanza.iptvreceiver.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.FileWatchHistoryStore
import io.github.antocanza.iptvreceiver.data.WatchHistoryEntry
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.ContentType
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun RefreshWatchHistory(model: ReceiverViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(model, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                model.refreshHistory().join()
                val expiration = model.history.value.entries.minOfOrNull {
                    it.watchedAtMillis + FileWatchHistoryStore.retentionMillis(it.target.item.type)
                }
                val remaining = expiration?.let { it - System.currentTimeMillis() }
                delay(remaining?.coerceIn(1L, 60_000L) ?: 60_000L)
            }
        }
    }
}

@Composable
internal fun LibraryGrid(singleColumn: Boolean, restore: Pair<String, Int>? = null, content: LazyGridScope.() -> Unit) {
    val single = singleColumn || LocalDensity.current.fontScale > 1.4f
    val grid = rememberLazyGridState()
    // A replayed title can move to the top of history while the player is open. Compose the
    // remembered row before requesting its button, keeping the scroll offset if still visible.
    if (restore != null) LaunchedEffect(restore) {
        withFrameNanos { }
        val layout = grid.layoutInfo
        if (restore.second in 0 until layout.totalItemsCount && layout.visibleItemsInfo.none { it.key == restore.first }) {
            grid.scrollToItem(restore.second)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyVerticalGrid(columns = if (single) GridCells.Fixed(1) else GridCells.Adaptive(380.dp),
            state = grid,
            modifier = Modifier.widthIn(max = if (single) 720.dp else 1200.dp).fillMaxSize(),
            contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun Modifier.tvLibraryFocus(active: Boolean, onFocus: () -> Unit): Modifier =
    if (!LocalTv.current) this else tvFocus().onFocusChanged { if (it.isFocused) onFocus() }.tvInitialFocus(active)

private val WatchHistoryEntry.rowKey: String get() = target.key.joinToString(separator = "\u0000")

@Composable
internal fun LibraryEmptyState(@DrawableRes icon: Int, message: String, help: String, action: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PreferenceIcon(icon)
        Text(message, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(help, Modifier.widthIn(max = 440.dp), style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action()
    }
}

@Composable
internal fun WatchHistoryScreen(state: HistoryState, retry: () -> Unit, play: (WatchTarget) -> Unit, details: (WatchTarget) -> Unit,
    loadMore: () -> Unit = {}) {
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val date = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale) }
    val time = remember(locale, zone) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone) }
    val byDay = remember(state.entries, zone) {
        state.entries.groupBy { Instant.ofEpochMilli(it.watchedAtMillis).atZone(zone).toLocalDate() }
    }
    val tv = LocalTv.current
    var rememberedRow by rememberSaveable { mutableStateOf<String?>(null) }
    var detailsFocused by rememberSaveable { mutableStateOf(false) }
    val touchOrigin = remember { rememberedRow }
    var pendingPage by rememberSaveable { mutableStateOf<Int?>(null) }
    val firstNewRow = pendingPage?.takeUnless { state.busy || state.failed }?.let { state.entries.getOrNull(it)?.rowKey }
    val rows = remember(tv, byDay, touchOrigin) {
        if (!tv && touchOrigin == null) emptyList()
        else byDay.flatMap { (day, entries) -> listOf("day-$day") + entries.map { it.rowKey } }
    }
    val activeRow = if (tv) firstNewRow ?: rememberedRow?.takeIf { it in rows } ?: state.entries.firstOrNull()?.rowKey else null
    val restore = (activeRow ?: touchOrigin)?.takeUnless { state.busy || state.failed }?.let { it to rows.indexOf(it) }
    LibraryGrid(singleColumn = tv || state.entries.size <= 1, restore = restore) {
        if (state.busy) item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.failed) item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(stringResource(R.string.watch_history_error), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = retry, modifier = Modifier.tvFocus().tvInitialFocus()) { Text(stringResource(R.string.retry)) }
            }
        }
        if (!state.busy && !state.failed && state.entries.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            LibraryEmptyState(R.drawable.ic_history, stringResource(R.string.watch_history_empty), stringResource(R.string.watch_history_help))
        }
        byDay.forEach { (day, entries) ->
            item(key = "day-$day", span = { GridItemSpan(maxLineSpan) }) {
                Text(date.format(day), Modifier.padding(top = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
            }
            items(entries, key = { it.rowKey }) { entry ->
                val active = !state.failed && entry.rowKey == activeRow
                HistoryCard(entry, time.format(Instant.ofEpochMilli(entry.watchedAtMillis)),
                    play = {
                        rememberedRow = entry.rowKey
                        play(it)
                    },
                    details = {
                        rememberedRow = entry.rowKey
                        details(it)
                    },
                    active = active, detailsFocused = detailsFocused && rememberedRow == activeRow) { secondary ->
                    if (entry.rowKey == firstNewRow) pendingPage = null
                    rememberedRow = entry.rowKey
                    detailsFocused = secondary
                }
            }
        }
        if (state.hasMore) item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedButton(onClick = {
                if (tv) pendingPage = state.entries.size
                loadMore()
            }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().tvFocus()) {
                Text(stringResource(R.string.watch_load_more))
            }
        }
        if (state.entries.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(R.string.watch_history_help), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HistoryCard(entry: WatchHistoryEntry, time: String, play: (WatchTarget) -> Unit, details: (WatchTarget) -> Unit,
    active: Boolean, detailsFocused: Boolean, onFocus: (Boolean) -> Unit) {
    val target = entry.target
    val type = target.item.type
    val title = target.item.title.ifBlank { stringResource(R.string.untitled) }
    val actionTitle = target.episode?.title?.takeIf { it.isNotBlank() } ?: title
    val content: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PreferenceIcon(when (type) {
                    ContentType.LIVE -> R.drawable.ic_live_tv
                    ContentType.MOVIE -> R.drawable.ic_movie
                    ContentType.SERIES -> R.drawable.ic_series
                }, MaterialTheme.colorScheme.secondary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(type.label() + " · " + time, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    target.episode?.let { episode ->
                        Text(stringResource(R.string.season_number, episode.season) + " · " +
                            stringResource(R.string.episode_number, episode.number, episode.title),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            entry.progress?.let { WatchProgressSummary(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val playLabel = stringResource(if (entry.progress?.canResume == true) R.string.resume_action else R.string.play)
                val playDescription = stringResource(R.string.action_for_title, playLabel, actionTitle)
                Button(onClick = { play(target) }, modifier = Modifier.tvLibraryFocus(active && !detailsFocused) { onFocus(false) }
                    .semantics { contentDescription = playDescription }) {
                    Icon(painterResource(R.drawable.ic_play), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(playLabel, Modifier.padding(start = 6.dp))
                }
                if (type != ContentType.LIVE) {
                    val description = stringResource(R.string.watch_history_details)
                    val detailsDescription = stringResource(R.string.action_for_title, description, actionTitle)
                    TextButton(onClick = { details(target) }, modifier = Modifier.tvLibraryFocus(active && detailsFocused) { onFocus(true) }
                        .semantics { contentDescription = detailsDescription }) {
                        Icon(painterResource(R.drawable.ic_info), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(description, Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
    // On TV a clickable parent would take focus away from the individual Play and Details actions.
    if (LocalTv.current) Card(modifier = Modifier.fillMaxWidth(), content = content)
    else Card(onClick = { play(target) }, modifier = Modifier.fillMaxWidth(), content = content)
}
