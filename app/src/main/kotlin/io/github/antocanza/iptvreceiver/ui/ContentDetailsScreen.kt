package io.github.antocanza.iptvreceiver.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.PlaybackProgress
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.ContentMetadata
import io.github.antocanza.iptvreceiver.model.Episode
import io.github.antocanza.iptvreceiver.model.Season
import io.github.antocanza.iptvreceiver.model.artworkUrls
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class DetailControl { Primary, Episode, Restart, Mark, Download, Season }

/** The TV's pinned play button and highlighted episode must always describe the same action. */
internal fun tvSeasonEpisode(episodes: List<Episode>, focusedId: String?, suggested: Episode?): Episode? =
    episodes.firstOrNull { it.id == focusedId }
        ?: episodes.firstOrNull { it.id == suggested?.id }
        ?: episodes.firstOrNull()

/** History contains a snapshot. Only the current, authorized series can supply a playable episode. */
internal fun episodeById(episodes: List<Episode>, id: String?): Episode? =
    if (id.isNullOrBlank()) null else episodes.firstOrNull { it.id == id }

/** The narrow layout also puts the overview, and some series put an About tab, above the season picker. */
internal fun episodeListStart(wide: Boolean, hasAbout: Boolean): Int =
    1 + (if (wide) 0 else 1) + (if (hasAbout) 1 else 0)

/** TV focus brings a partly visible control into view. Touch has no subsequent focus request. */
internal fun episodeRowVisible(top: Int, bottom: Int, viewportStart: Int, viewportEnd: Int, tv: Boolean): Boolean =
    if (tv) top < viewportEnd && bottom > viewportStart
    else top >= viewportStart && bottom <= viewportEnd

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
    returnEpisode: Episode? = null,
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
    val tv = LocalTv.current
    val suggested = remember(series, progress.entries) { continueEpisode(item, series?.episodes.orEmpty(), progress.entries) }
    val movieProgress = progress.entries[WatchTarget(item).key]
    val progressReady = !progress.busy && !progress.failed
    // Seed a new entry once. A later choice in this screen outranks the Home/history shortcut.
    val initialEpisode = remember(series, returnEpisode) {
        val rows = series?.episodes.orEmpty()
        episodeById(rows, returnEpisode?.id) ?: returnEpisode?.takeIf { it.season > 0 && it.number > 0 }?.let { previous ->
            // A saved SD stream can now have an HD representative with a different provider ID.
            rows.singleOrNull { it.season == previous.season && it.number == previous.number }
        }
    }
    var selectedSeason by rememberSaveable(item.id) { mutableStateOf(initialEpisode?.season) }
    LaunchedEffect(item.id, series, progressReady) {
        if (!tv && selectedSeason == null && progressReady) selectedSeason = suggested?.season ?: seasons.firstOrNull()
    }
    val seasonNumber = selectedSeason?.takeIf { it in seasons } ?: suggested?.season ?: seasons.firstOrNull()
    val seasonInfo = series?.seasons?.firstOrNull { it.number == seasonNumber }
    val episodes = remember(series, seasonNumber) { series?.episodes?.filter { it.season == seasonNumber }
        ?.sortedWith(compareBy<Episode> { it.number }.thenBy { it.id }).orEmpty() }
    var selectedEpisodeId by rememberSaveable(item.id) { mutableStateOf(initialEpisode?.id) }
    var control by rememberSaveable(item.id) {
        mutableStateOf(if (initialEpisode != null) DetailControl.Episode else DetailControl.Primary)
    }
    val continuation = if (tv) tvSeasonEpisode(episodes, selectedEpisodeId, suggested) else suggested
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
    val primaryRequester = remember { FocusRequester() }
    val toList = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionRight else Key.DirectionLeft
    fun focusEpisode(episode: Episode, action: DetailControl) {
        selectedSeason = episode.season
        selectedEpisodeId = episode.id
        control = action
    }
    // Autoplay can advance into a different season while this entry is off-screen.
    // Apply each new destination only once so ordinary browsing retains its own focus.
    var lastReturnId by rememberSaveable(item.id) { mutableStateOf(initialEpisode?.id) }
    LaunchedEffect(initialEpisode?.id) {
        if (initialEpisode != null && initialEpisode.id != lastReturnId) {
            lastReturnId = initialEpisode.id
            about = false
            focusEpisode(initialEpisode, DetailControl.Episode)
        }
    }
    fun playSelected(episode: Episode, restart: Boolean) {
        // Continue can advance while the player is open. Back still belongs to the episode just played.
        about = false
        focusEpisode(episode, DetailControl.Episode)
        playEpisode(episode, restart)
    }
    val primary: @Composable () -> Unit = {
        if (movie != null || continuation != null) {
            val intoList = if (!tv) Modifier else Modifier.focusRequester(primaryRequester).onPreviewKeyEvent { event ->
                if (event.key != toList || showAbout || continuation == null) false
                else {
                    if (event.type == KeyEventType.KeyDown) focusEpisode(continuation, DetailControl.Episode)
                    true
                }
            }
            Button(onClick = {
                if (movie != null) playMovie(movie.item, false)
                else if (continuation != null) playSelected(continuation, false)
            }, enabled = canPlay, modifier = intoList.fillMaxWidth().heightIn(min = 52.dp)
                .tvLibraryFocus(canPlay && control == DetailControl.Primary) { control = DetailControl.Primary }) {
                Icon(painterResource(R.drawable.ic_play), null)
                Text(watchPlayLabel(currentPoint), Modifier.padding(start = 8.dp))
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val wide = maxWidth >= 780.dp && maxHeight >= 360.dp && scale <= 1.35f
        val small = maxWidth < 410.dp || scale > 1.3f
        val rowToRestore = when {
            showAbout || !progressReady || control == DetailControl.Primary || control == DetailControl.Season -> null
            tv -> continuation
            else -> episodeById(episodes, selectedEpisodeId)
        }
        if (rowToRestore != null) {
            val owner = LocalLifecycleOwner.current
            LaunchedEffect(owner, rowToRestore.id, episodes, wide, hasAbout) {
                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    // Keep the existing LazyColumn offset whenever possible. A distant row needs to
                    // enter composition before its TV play button can request focus.
                    val start = episodeListStart(wide, hasAbout)
                    // Progress controls can increase the height of the rows as the player closes.
                    if (!tv) withFrameNanos { }
                    val layout = snapshotFlow { listState.layoutInfo }.first { it.totalItemsCount == start + episodes.size }
                    val row = layout.visibleItemsInfo.firstOrNull { it.key == "episode:${rowToRestore.id}" }
                    if (row == null || !episodeRowVisible(row.offset, row.offset + row.size,
                            layout.viewportStartOffset, layout.viewportEndOffset, tv)) {
                        listState.scrollToItem(start + episodes.indexOf(rowToRestore))
                    }
                    // Touch only needs a one-time scroll. A later rotation should keep the reader's new position.
                    if (!tv) control = DetailControl.Primary
                }
            }
        }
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
                    LibraryStar(item, series?.episodes)
                }
                if (progress.busy || progress.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (progress.failed) {
                    Text(stringResource(R.string.watch_progress_error), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = retryProgress, modifier = Modifier.tvFocus().tvInitialFocus()) {
                        Text(stringResource(R.string.retry))
                    }
                } else if (progressReady && movie != null) {
                    WatchProgressSummary(movieProgress)
                } else if (progressReady && continuation != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (progress.entries.isEmpty() || (tv && suggested != continuation)) {
                            Text(stringResource(R.string.season_number, continuation.season),
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                            Text(episodeLabel(continuation), style = MaterialTheme.typography.titleMedium)
                            if (tv && currentPoint != null) WatchProgressSummary(currentPoint)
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
                            if (movieProgress != null) TextButton(onClick = { playMovie(movie.item, true) }, enabled = canPlay,
                                modifier = Modifier.tvLibraryFocus(canPlay && control == DetailControl.Restart) { control = DetailControl.Restart }) {
                                Icon(painterResource(R.drawable.ic_history), null, Modifier.size(18.dp))
                                Text(stringResource(R.string.restart_action), Modifier.padding(start = 6.dp))
                            }
                            TextButton(onClick = { setWatched(null, movieProgress?.watched != true) }, enabled = canPlay,
                                modifier = Modifier.tvLibraryFocus(canPlay && control == DetailControl.Mark) { control = DetailControl.Mark }) {
                                Icon(painterResource(R.drawable.ic_check_circle), null, Modifier.size(18.dp))
                                Text(stringResource(if (movieProgress?.watched == true) R.string.watch_mark_unwatched else R.string.watch_mark_watched),
                                    Modifier.padding(start = 6.dp))
                            }
                        }
                        DownloadAction(WatchTarget(movie.item), downloaded, downloadBusy, download, openDownloads,
                            modifier = Modifier.tvLibraryFocus(!downloadBusy && control == DetailControl.Download) { control = DetailControl.Download })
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
                        SeasonPicker(seasons, series.seasons, seasonNumber, count,
                            Modifier.tvLibraryFocus(control == DetailControl.Season) { control = DetailControl.Season }) {
                            selectedSeason = it
                            selectedEpisodeId = null
                        }
                        seasonInfo?.description?.takeIf { it.isNotBlank() }?.let { Synopsis(it, collapsedLines = 2) }
                    }
                    items(episodes, key = { "episode:${it.id}" }) { episode ->
                        val target = WatchTarget(item, episode)
                        val point = progress.entries[target.key]
                        if (tv) TvEpisodeCard(episode, point, progressReady, canPlay,
                            visible = "episode:${episode.id}" in visibleKeys,
                            active = control.takeIf { continuation == episode },
                            primary = primaryRequester.takeIf { wide && canPlay },
                            play = { restart -> playSelected(episode, restart) },
                            mark = { setWatched(episode, point?.watched != true) },
                            onFocus = { focusEpisode(episode, it) }) {
                            DownloadAction(target, downloaded, downloadBusy, download, openDownloads, compact = true,
                                modifier = Modifier.tvLibraryFocus(!downloadBusy && continuation == episode && control == DetailControl.Download) {
                                    focusEpisode(episode, DetailControl.Download)
                                })
                        } else EpisodeCard(episode, point, progressReady, canPlay, small,
                            selected = episode.id == selectedEpisodeId,
                            visible = "episode:${episode.id}" in visibleKeys,
                            play = { restart -> playSelected(episode, restart) },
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
private fun SeasonPicker(seasons: List<Int>, metadata: List<Season>, selected: Int, count: String, modifier: Modifier,
    onSelect: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val labels = remember(metadata) { metadata.associate { it.number to it.name } }
    val selectedLabel = labels[selected]?.takeIf { it.isNotBlank() } ?: stringResource(R.string.season_number, selected)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (seasons.size == 1) Text(selectedLabel, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleMedium)
        else Box {
            FilledTonalButton(onClick = { choosing = true }, modifier = modifier.heightIn(min = 48.dp)) {
                Text(selectedLabel, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.padding(start = 8.dp))
            }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                seasons.forEach { number ->
                    val name = labels[number]?.takeIf { it.isNotBlank() } ?: stringResource(R.string.season_number, number)
                    DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(number); choosing = false },
                        modifier = Modifier.tvFocus().tvInitialFocus(selected == number),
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

/** Keep the same action in a vertical lane. Up and Down on Play never cross a row of secondary controls. */
@Composable
private fun TvEpisodeCard(episode: Episode, point: PlaybackProgress?, ready: Boolean, enabled: Boolean, visible: Boolean,
    active: DetailControl?, primary: FocusRequester?, play: (Boolean) -> Unit, mark: () -> Unit,
    onFocus: (DetailControl) -> Unit, download: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.action_for_title, watchPlayLabel(point), episode.title)
    val returnToPlay = if (primary == null) Modifier else Modifier.focusProperties { start = primary }
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainer, MaterialTheme.shapes.medium).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(returnToPlay.weight(1f)
            .tvLibraryFocus(enabled && active == DetailControl.Episode) { onFocus(DetailControl.Episode) }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label) { play(false) }.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                if (episode.imageUrls.isNotEmpty()) ProviderArtwork(episode.imageUrls,
                    Modifier.width(72.dp).clip(MaterialTheme.shapes.small), visible = visible)
                Icon(painterResource(R.drawable.ic_play), contentDescription = null,
                    modifier = Modifier.background(colors.primaryContainer, CircleShape).padding(5.dp), tint = colors.primary)
            }
            EpisodeSummary(episode, point, ready)
        }
        if (ready) {
            if (point != null) {
                val restart = stringResource(R.string.action_for_title, stringResource(R.string.restart_action), episode.title)
                if (enabled) ActionIcon(R.drawable.ic_history, restart,
                    Modifier.tvLibraryFocus(active == DetailControl.Restart) { onFocus(DetailControl.Restart) }) { play(true) }
                else Spacer(Modifier.size(48.dp))
            }
            val action = stringResource(if (point?.watched == true) R.string.watch_mark_unwatched else R.string.watch_mark_watched)
            if (enabled) ActionIcon(R.drawable.ic_check_circle, stringResource(R.string.action_for_title, action, episode.title),
                Modifier.tvLibraryFocus(active == DetailControl.Mark) { onFocus(DetailControl.Mark) },
                selected = point?.watched == true, onClick = mark)
            else Spacer(Modifier.size(48.dp))
        }
        Box(Modifier.widthIn(max = 112.dp)) { download() }
    }
}

@Composable
private fun RowScope.EpisodeSummary(episode: Episode, point: PlaybackProgress?, ready: Boolean) {
    val colors = MaterialTheme.colorScheme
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
}

@Composable
private fun EpisodeCard(episode: Episode, point: PlaybackProgress?, ready: Boolean, enabled: Boolean, small: Boolean,
    selected: Boolean, visible: Boolean, play: (Boolean) -> Unit, mark: () -> Unit, download: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val playLabel = stringResource(R.string.action_for_title, watchPlayLabel(point), episode.title)
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (selected) colors.secondaryContainer else colors.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClickLabel = playLabel) { play(false) }
            .padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (episode.imageUrls.isNotEmpty() && !small) ProviderArtwork(episode.imageUrls,
                Modifier.width(102.dp).clip(MaterialTheme.shapes.small), visible = visible)
            EpisodeSummary(episode, point, ready)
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
    val tv = LocalTv.current
    Column {
        Text(text, maxLines = if (expanded && !tv) Int.MAX_VALUE else collapsedLines, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow })
        if (overflows || expanded) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.tvFocus()) {
            Icon(painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more), contentDescription = null)
            Text(stringResource(if (expanded) R.string.metadata_show_less else R.string.metadata_read_more), Modifier.padding(start = 8.dp))
        }
    }
    if (expanded && tv) TvDetailsDialog(stringResource(R.string.watch_history_details), { expanded = false }) { Text(text) }
}

@Composable
private fun Credits(metadata: ContentMetadata) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val credits: @Composable () -> Unit = {
        metadata.director?.let { Text(stringResource(R.string.metadata_director, it)) }
        metadata.cast?.let { Text(stringResource(R.string.metadata_cast, it)) }
        metadata.country?.let { Text(stringResource(R.string.metadata_country, it)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.tvFocus()) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null)
            Text(stringResource(if (expanded) R.string.metadata_show_less else R.string.metadata_more_details), Modifier.padding(start = 8.dp))
        }
        if (expanded) {
            if (LocalTv.current) TvDetailsDialog(stringResource(R.string.metadata_more_details), { expanded = false }, credits)
            else credits()
        }
    }
}

@Composable
private fun TvDetailsDialog(title: String, dismiss: () -> Unit, content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }, confirmButton = {
        TextButton(onClick = dismiss, modifier = Modifier.tvFocus().tvInitialFocus().onPreviewKeyEvent {
            val direction = when (it.key) {
                Key.DirectionUp -> -1
                Key.DirectionDown -> 1
                else -> return@onPreviewKeyEvent false
            }
            if (it.type == KeyEventType.KeyDown) scope.launch { scroll.scrollBy(direction * scroll.viewportSize * 0.8f) }
            true
        }) { Text(stringResource(R.string.dismiss)) }
    })
}

@Composable
private fun TrailerButton(url: String) {
    val handler = LocalUriHandler.current
    val context = LocalContext.current
    val unavailable = stringResource(R.string.metadata_trailer_unavailable)
    TextButton(onClick = {
        try { handler.openUri(url) } catch (_: IllegalArgumentException) { Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show() }
    }, modifier = Modifier.fillMaxWidth().tvFocus()) {
        Icon(painterResource(R.drawable.ic_trailer), contentDescription = null)
        Text(stringResource(R.string.metadata_watch_trailer), Modifier.padding(start = 8.dp))
    }
}
