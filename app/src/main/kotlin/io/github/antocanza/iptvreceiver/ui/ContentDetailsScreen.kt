package io.github.antocanza.iptvreceiver.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.PlaybackProgress
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentMetadata
import io.github.antocanza.iptvreceiver.model.Episode
import io.github.antocanza.iptvreceiver.model.Season
import io.github.antocanza.iptvreceiver.model.artworkUrls

@Composable
internal fun DetailsScreen(
    state: DetailsState,
    item: CatalogItem,
    retry: () -> Unit,
    playMovie: (CatalogItem, Boolean) -> Unit,
    playEpisode: (Episode, Boolean) -> Unit,
    progress: DetailProgressState = DetailProgressState(busy = false),
    retryProgress: () -> Unit = {},
    setWatched: (Episode?, Boolean) -> Unit = { _, _ -> },
    download: (WatchTarget) -> Unit = {},
    downloaded: Set<List<String>> = emptySet(),
    downloadBusy: Boolean = false,
    openDownloads: () -> Unit = {},
) {
    if (state.busy) { Loading(); return }
    state.error?.let { ErrorState(it, retry); return }
    val series = state.series
    val movie = state.movie
    val metadata = movie?.item?.metadata ?: series?.metadata ?: item.metadata
    val title = movie?.item?.title ?: series?.title ?: item.title
    val poster = movie?.item?.artworkUrls ?: series?.imageUrls?.ifEmpty { item.artworkUrls } ?: item.artworkUrls
    val description = movie?.description ?: series?.description.orEmpty()
    val seasons = remember(series) { series?.episodes?.map { it.season }?.distinct()?.sorted().orEmpty() }
    val continuation = remember(series, progress.entries) { continueEpisode(item, series?.episodes.orEmpty(), progress.entries) }
    val movieProgress = progress.entries[WatchTarget(item).key]
    val progressReady = !progress.busy && !progress.failed
    var selectedSeason by rememberSaveable(item.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(item.id, series, progressReady) {
        if (selectedSeason == null && progressReady) selectedSeason = continuation?.season ?: seasons.firstOrNull()
    }
    val seasonNumber = selectedSeason?.takeIf { it in seasons } ?: continuation?.season ?: seasons.firstOrNull()
    val seasonInfo = series?.seasons?.firstOrNull { it.number == seasonNumber }
    val episodes = remember(series, seasonNumber) { series?.episodes?.filter { it.season == seasonNumber }
        ?.sortedWith(compareBy<Episode> { it.number }.thenBy { it.id }).orEmpty() }
    val listState = rememberLazyListState()
    val visibleKeys by remember { derivedStateOf {
        listState.layoutInfo.visibleItemsInfo.filter {
            it.offset < listState.layoutInfo.viewportEndOffset && it.offset + it.size > listState.layoutInfo.viewportStartOffset
        }.mapTo(mutableSetOf()) { it.key }
    } }
    val hasAbout = description.isNotBlank() || metadata.cast != null || metadata.director != null ||
        metadata.country != null || metadata.trailerUrl != null || metadata.backdropUrls.isNotEmpty()
    var about by rememberSaveable(item.id) { mutableStateOf(false) }
    val showAbout = series == null || seasons.isEmpty() || (hasAbout && about)
    val canPlay = progressReady && !progress.saving
    val currentPoint = if (continuation != null) progress.entries[WatchTarget(item, continuation).key] else movieProgress
    val primary: @Composable () -> Unit = {
        if (movie != null || continuation != null) {
            Button(onClick = {
                if (movie != null) playMovie(movie.item, false)
                else if (continuation != null) playEpisode(continuation, false)
            }, enabled = canPlay, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Icon(painterResource(R.drawable.ic_play), null)
                Text(watchPlayLabel(currentPoint), Modifier.padding(start = 8.dp))
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val wide = maxWidth >= 780.dp && maxHeight >= 360.dp && scale <= 1.35f
        val small = maxWidth < 410.dp || scale > 1.3f
        val overview: @Composable (Boolean) -> Unit = { visible ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ProviderArtwork(poster, Modifier.width(if (small) 78.dp else if (wide) 118.dp else 108.dp)
                        .clip(MaterialTheme.shapes.medium), visible = visible, ratio = 2f / 3,
                        fallbackIcon = item.type.symbol())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title.ifBlank { stringResource(R.string.untitled) }, style = MaterialTheme.typography.titleLarge)
                        MetadataSummary(metadata, compact = series != null)
                        if (metadata.genres.isNotEmpty()) Text(metadata.genres.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (progress.busy || progress.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (progress.failed) {
                    Text(stringResource(R.string.watch_progress_error), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = retryProgress) { Text(stringResource(R.string.retry)) }
                } else if (progressReady && movie != null) {
                    WatchProgressSummary(movieProgress)
                } else if (progressReady && continuation != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (progress.entries.isEmpty()) {
                            Text(stringResource(R.string.season_number, continuation.season),
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                            Text(episodeLabel(continuation), style = MaterialTheme.typography.titleMedium)
                        } else {
                            Text(stringResource(R.string.watch_continue_episode, continuation.season, continuation.number),
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                            Text(continuation.title.ifBlank { stringResource(R.string.untitled) }, style = MaterialTheme.typography.titleMedium)
                            WatchProgressSummary(currentPoint)
                        }
                    }
                    if (!wide) primary()
                }
            }
        }
        val content: @Composable (Modifier) -> Unit = { modifier ->
            LazyColumn(modifier, state = listState, contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!wide) item(key = "heading") { overview("heading" in visibleKeys) }
                if (movie != null) item(key = "movie-actions") {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (progressReady) {
                            if (movieProgress != null) TextButton(onClick = { playMovie(movie.item, true) }, enabled = canPlay) {
                                Icon(painterResource(R.drawable.ic_history), null, Modifier.size(18.dp))
                                Text(stringResource(R.string.restart_action), Modifier.padding(start = 6.dp))
                            }
                            TextButton(onClick = { setWatched(null, movieProgress?.watched != true) }, enabled = canPlay) {
                                Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(18.dp))
                                Text(stringResource(if (movieProgress?.watched == true) R.string.watch_mark_unwatched else R.string.watch_mark_watched),
                                    Modifier.padding(start = 6.dp))
                            }
                        }
                        DownloadAction(WatchTarget(movie.item), downloaded, downloadBusy, download, openDownloads)
                    }
                }
                if (series != null && seasons.isNotEmpty() && hasAbout) item(key = "section") {
                    BrowseTabs(stringResource(R.string.details_episodes), stringResource(R.string.details_about),
                        about, Modifier.fillMaxWidth()) { about = it }
                }
                if (showAbout && hasAbout) {
                    if (metadata.backdropUrls.isNotEmpty()) item(key = "backdrop") {
                        ProviderArtwork(metadata.backdropUrls, Modifier.clip(MaterialTheme.shapes.large),
                            visible = "backdrop" in visibleKeys, ratio = if (wide) 3.2f else 2.4f)
                    }
                    if (description.isNotBlank()) item(key = "description") { Synopsis(description) }
                    if (metadata.cast != null || metadata.director != null || metadata.country != null) {
                        item(key = "credits") { Credits(metadata) }
                    }
                    metadata.trailerUrl?.let { url -> item(key = "trailer") { TrailerButton(url) } }
                }
                if (series != null && !showAbout && seasonNumber != null) {
                    item(key = "season-picker") {
                        val count = if (progressReady) stringResource(R.string.watch_season_count,
                            episodes.count { progress.entries[WatchTarget(item, it).key]?.watched == true }, episodes.size)
                            else stringResource(R.string.season_episode_count, episodes.size)
                        SeasonPicker(seasons, series.seasons, seasonNumber, count) { selectedSeason = it }
                        seasonInfo?.description?.takeIf { it.isNotBlank() }?.let { Synopsis(it, collapsedLines = 2) }
                    }
                    items(episodes, key = { "episode:${it.id}" }) { episode ->
                        val target = WatchTarget(item, episode)
                        val point = progress.entries[target.key]
                        EpisodeCard(episode, point, progressReady, canPlay, small,
                            visible = "episode:${episode.id}" in visibleKeys,
                            play = { restart -> playEpisode(episode, restart) },
                            mark = { setWatched(episode, point?.watched != true) }) {
                            DownloadAction(target, downloaded, downloadBusy, download, openDownloads, compact = true)
                        }
                    }
                }
                if (series != null && series.episodes.isEmpty()) item(key = "empty") {
                    Text(stringResource(R.string.empty_category))
                }
            }
        }
        if (wide) {
            // Keep the title and play action in view while episodes or credits scroll independently.
            Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(0.39f).fillMaxHeight().padding(vertical = 12.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { overview(true) }
                    primary()
                }
                content(Modifier.weight(0.61f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                content(Modifier.fillMaxWidth().weight(1f))
                if (movie != null) Box(Modifier.padding(vertical = 8.dp)) { primary() }
            }
        }
    }
}

@Composable
private fun SeasonPicker(seasons: List<Int>, metadata: List<Season>, selected: Int, count: String, onSelect: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val labels = remember(metadata) { metadata.associate { it.number to it.name } }
    val selectedLabel = labels[selected]?.takeIf { it.isNotBlank() } ?: stringResource(R.string.season_number, selected)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (seasons.size == 1) Text(selectedLabel, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleMedium)
        else Box {
            FilledTonalButton(onClick = { choosing = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(selectedLabel, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.padding(start = 8.dp))
            }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                seasons.forEach { number ->
                    val name = labels[number]?.takeIf { it.isNotBlank() } ?: stringResource(R.string.season_number, number)
                    DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(number); choosing = false },
                        trailingIcon = { RadioButton(selected = selected == number, onClick = null) })
                }
            }
        }
        Text(count, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun episodeLabel(episode: Episode) = stringResource(R.string.episode_number, episode.number,
    episode.title.ifBlank { stringResource(R.string.untitled) })

@Composable
private fun EpisodeCard(episode: Episode, point: PlaybackProgress?, ready: Boolean, enabled: Boolean, small: Boolean,
    visible: Boolean, play: (Boolean) -> Unit, mark: () -> Unit, download: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val playLabel = stringResource(R.string.action_for_title, watchPlayLabel(point), episode.title)
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClickLabel = playLabel) { play(false) }
            .padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (episode.imageUrls.isNotEmpty() && !small) ProviderArtwork(episode.imageUrls,
                Modifier.width(102.dp).clip(MaterialTheme.shapes.small), visible = visible)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(episodeLabel(episode), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                episode.durationSeconds?.let {
                    Text(stringResource(R.string.metadata_minutes, (it + 59) / 60),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
                if (episode.description.isNotBlank()) Text(episode.description, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                if (ready) WatchProgressSummary(point)
            }
            Box(Modifier.size(44.dp).background(if (enabled) colors.primaryContainer else colors.surfaceContainerHigh, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_play), null, tint = if (enabled) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ready) {
                if (point != null) {
                    val restartLabel = stringResource(R.string.restart_action)
                    val description = stringResource(R.string.action_for_title, restartLabel, episode.title)
                    TextButton(onClick = { play(true) }, enabled = enabled, modifier = Modifier.semantics { contentDescription = description }) {
                        Text(restartLabel)
                    }
                }
                val markLabel = stringResource(if (point?.watched == true) R.string.watch_mark_unwatched else R.string.watch_mark_watched)
                val description = stringResource(R.string.action_for_title, markLabel, episode.title)
                TextButton(onClick = mark, enabled = enabled, modifier = Modifier.semantics { contentDescription = description }) {
                    Text(markLabel)
                }
            }
            download()
        }
    }
}

@Composable
internal fun Synopsis(text: String, collapsedLines: Int = 5) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Column {
        Text(text, maxLines = if (expanded) Int.MAX_VALUE else collapsedLines, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow })
        if (overflows || expanded) TextButton(onClick = { expanded = !expanded }) {
            Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more), contentDescription = null)
            Text(stringResource(if (expanded) R.string.metadata_show_less else R.string.metadata_read_more), Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun Credits(metadata: ContentMetadata) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null)
            Text(stringResource(if (expanded) R.string.metadata_show_less else R.string.metadata_more_details), Modifier.padding(start = 8.dp))
        }
        if (expanded) {
            metadata.director?.let { Text(stringResource(R.string.metadata_director, it)) }
            metadata.cast?.let { Text(stringResource(R.string.metadata_cast, it)) }
            metadata.country?.let { Text(stringResource(R.string.metadata_country, it)) }
        }
    }
}

@Composable
private fun TrailerButton(url: String) {
    val handler = LocalUriHandler.current
    val context = LocalContext.current
    val unavailable = stringResource(R.string.metadata_trailer_unavailable)
    TextButton(onClick = {
        try { handler.openUri(url) } catch (_: IllegalArgumentException) { Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show() }
    }, modifier = Modifier.fillMaxWidth()) {
        Icon(painterResource(R.drawable.ic_trailer), contentDescription = null)
        Text(stringResource(R.string.metadata_watch_trailer), Modifier.padding(start = 8.dp))
    }
}
