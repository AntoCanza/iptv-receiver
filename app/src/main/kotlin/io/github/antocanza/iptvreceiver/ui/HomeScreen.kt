package io.github.antocanza.iptvreceiver.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.WatchHistoryEntry
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.ContentType
import kotlinx.coroutines.launch

internal fun continueWatching(history: HistoryState): List<WatchHistoryEntry> = resumeShelf(history, LibraryState())

// Each series owns just one tile, even after the viewer changes episode in its details.
private val WatchHistoryEntry.shelfKey get() = "resume:${target.item.type.name}:${target.item.id}"

@DrawableRes
internal fun ContentType.symbol() = when (this) {
    ContentType.LIVE -> R.drawable.ic_live_tv
    ContentType.MOVIE -> R.drawable.ic_movie
    ContentType.SERIES -> R.drawable.ic_series
}

@Composable
internal fun ReceiverBrand(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_receiver), null, modifier)
}

@Composable
internal fun HomeScreen(connectionName: String, history: HistoryState, browse: (ContentType) -> Unit,
    search: () -> Unit, settings: () -> Unit, guide: () -> Unit, openHistory: () -> Unit, downloads: () -> Unit,
    resume: (WatchTarget) -> Unit) {
    val library = LocalPersonalLibrary.current
    val recent = remember(history, library?.state?.next, library?.state?.data?.hidden) {
        if (library == null) continueWatching(history) else resumeShelf(history, library.state)
    }
    if (LocalTv.current) {
        TvHome(connectionName, recent, browse, search, settings, guide, openHistory, downloads, library?.play ?: resume)
        return
    }
    val colors = MaterialTheme.colorScheme
    val gradient = Brush.verticalGradient(listOf(Color(0xFF101D32), colors.background))
    BoxWithConstraints(Modifier.fillMaxSize().background(gradient).safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter) {
        val width = maxWidth.coerceAtMost(1360.dp)
        val scale = LocalDensity.current.fontScale
        val wide = width >= 740.dp && scale <= 1.45f
        val tablet = width >= 540.dp && scale <= 1.45f
        val inset = if (wide) 28.dp else 16.dp
        val gap = if (wide) 16.dp else 12.dp
        val primaryHeight = when {
            wide && recent.isNotEmpty() -> (maxHeight - 332.dp).coerceIn(144.dp, 238.dp)
            wide -> (maxHeight - 230.dp).coerceIn(164.dp, 296.dp)
            tablet -> (maxHeight * 0.17f).coerceIn(110.dp, 170.dp)
            else -> 94.dp
        }
        Column(Modifier.width(width).verticalScroll(rememberScrollState()).padding(horizontal = inset)
            .padding(top = if (wide) 14.dp else 8.dp, bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (tablet) 12.dp else 4.dp)) {
                if (width > 350.dp) ReceiverBrand(Modifier.size(if (tablet) 42.dp else 32.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.app_name), style = if (tablet) MaterialTheme.typography.titleLarge
                        else MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(connectionName, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                MyLists(compact = !wide || width < 900.dp)
                if (tablet) {
                    FilledTonalButton(onClick = search, modifier = Modifier.heightIn(min = 48.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.surfaceContainerHighest,
                            contentColor = colors.onSurface)) {
                        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(21.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(if (width > 900.dp && scale <= 1.16f) R.string.search_everything else R.string.home_search))
                    }
                    TextButton(onClick = settings, colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurface)) {
                        Icon(painterResource(R.drawable.ic_settings), null, Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings))
                    }
                } else {
                    IconButton(onClick = search) { Icon(painterResource(R.drawable.ic_search), stringResource(R.string.home_search)) }
                    IconButton(onClick = settings) { Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings)) }
                }
            }
            Spacer(Modifier.height(if (wide && recent.isEmpty()) 30.dp else gap))
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    ContentType.entries.forEach { type ->
                        Destination(type, primaryHeight, true, Modifier.weight(1f)) { browse(type) }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    ContentType.entries.forEach { type ->
                        Destination(type, primaryHeight, false, Modifier.fillMaxWidth()) { browse(type) }
                    }
                }
            }
            Spacer(Modifier.height(gap))
            val shortcuts = listOf(
                Triple(R.drawable.ic_calendar, stringResource(R.string.tv_guide), guide),
                Triple(R.drawable.ic_history, stringResource(R.string.watch_history), openHistory),
                Triple(R.drawable.ic_download, stringResource(R.string.downloads), downloads),
            )
            if (tablet) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    shortcuts.forEach { (icon, label, action) ->
                        Surface(onClick = action, modifier = Modifier.weight(1f).fillMaxHeight(),
                            color = colors.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                            if (wide) {
                                PreferenceRow(icon, label, minHeight = if (recent.isEmpty()) 82.dp else 68.dp) {
                                    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = colors.onSurfaceVariant)
                                }
                            } else Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(painterResource(icon), null, tint = colors.primary)
                                Text(label, style = MaterialTheme.typography.titleSmall)
                            }
                        }
                    }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shortcuts.forEach { (icon, label, action) ->
                    Surface(onClick = action, color = colors.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                        PreferenceRow(icon, label, minHeight = 60.dp) {
                            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            if (recent.isNotEmpty()) {
                val shelf = rememberLazyListState()
                val scope = rememberCoroutineScope()
                val slots = minOf(recent.size, if (wide) 3 else if (tablet) 2 else 1)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.continue_watching),
                        Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    if (recent.size > slots) {
                        IconButton(enabled = shelf.canScrollBackward, onClick = {
                            scope.launch { shelf.animateScrollToItem((shelf.firstVisibleItemIndex - slots).coerceAtLeast(0)) }
                        }) {
                            Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.previous_titles),
                                Modifier.scale(-1f, 1f))
                        }
                        IconButton(enabled = shelf.canScrollForward, onClick = {
                            scope.launch { shelf.animateScrollToItem((shelf.firstVisibleItemIndex + slots).coerceAtMost(recent.size - slots)) }
                        }) {
                            Icon(painterResource(R.drawable.ic_chevron_right), stringResource(R.string.next_titles))
                        }
                    }
                }
                val space = width - inset * 2
                val tile = (space - gap * (slots - 1)) / slots
                LazyRow(state = shelf, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    items(recent, key = { it.shelfKey }) { entry ->
                        ResumeTile(entry, tile, library?.play ?: resume)
                    }
                }
            }
        }
    }
}

/** Fixed columns keep each primary destination directly above its secondary action. */
@Composable
private fun TvHome(connectionName: String, recent: List<WatchHistoryEntry>, browse: (ContentType) -> Unit,
    search: () -> Unit, settings: () -> Unit, guide: () -> Unit, history: () -> Unit, downloads: () -> Unit,
    resume: (WatchTarget) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val first = ContentType.LIVE.name
    var last by rememberSaveable { mutableStateOf(first) }
    var lastSlot by rememberSaveable { mutableIntStateOf(0) }
    var start by remember { mutableStateOf(last) }
    val ids = recent.map { it.shelfKey }
    val target = if (start.startsWith("resume:") && start !in ids) {
        // A completed title may have disappeared. Stay on the shelf, or its history shortcut.
        ids.getOrNull(lastSlot) ?: ids.lastOrNull() ?: R.string.watch_history.toString()
    } else start
    val gap = 16.dp
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF13243D), colors.background)))
        .safeDrawingPadding().padding(horizontal = 38.dp)) {
        val width = maxWidth
        val height = (maxHeight - if (recent.isEmpty()) 224.dp else 348.dp).coerceIn(150.dp, 300.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(gap)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ReceiverBrand(Modifier.size(44.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                    Text(connectionName, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                MyLists(compact = width < 820.dp, focus = target == "lists") { last = "lists" }
                FilledTonalButton(onClick = { last = "search"; search() }, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.tvFocus().tvInitialFocus(target == "search").heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.ic_search), null)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.home_search))
                }
                FilledTonalButton(onClick = { last = "settings"; settings() }, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.tvFocus().tvInitialFocus(target == "settings").heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.ic_settings), null)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.settings))
                }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                ContentType.entries.forEach { type ->
                    Destination(type, height, true, Modifier.weight(1f).fillMaxHeight().tvFocus().tvInitialFocus(target == type.name)) {
                        last = type.name
                        browse(type)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf(Triple(R.drawable.ic_calendar, R.string.tv_guide, guide),
                    Triple(R.drawable.ic_history, R.string.watch_history, history),
                    Triple(R.drawable.ic_download, R.string.downloads, downloads)).forEach { (icon, label, open) ->
                    val id = label.toString()
                    Surface(onClick = { last = id; open() }, shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHigh,
                        modifier = Modifier.weight(1f).fillMaxHeight().tvFocus().tvInitialFocus(target == id)) {
                        PreferenceRow(icon, stringResource(label), minHeight = 66.dp) {
                            Icon(painterResource(R.drawable.ic_chevron_right), null, tint = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            if (recent.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.continue_watching), style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).semantics { heading() })
                    Text(stringResource(R.string.library_hold_hide), style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant)
                }
                // This shelf is capped at eight. Keep all focus targets attached during reordering.
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    val slots = minOf(recent.size, 3)
                    val tile = (width - gap * (slots - 1)) / slots
                    recent.forEachIndexed { index, entry ->
                        val id = ids[index]
                        key(id) {
                            ResumeTile(entry, tile, {
                                last = id
                                lastSlot = index
                                resume(it)
                            }, Modifier.tvFocus().tvInitialFocus(id == target)) {
                                start = id
                                last = id
                                lastSlot = index
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Destination(type: ContentType, minHeight: Dp, wide: Boolean, modifier: Modifier, open: () -> Unit) {
    val scene = when (type) {
        ContentType.LIVE -> R.drawable.home_live
        ContentType.MOVIE -> R.drawable.home_movies
        ContentType.SERIES -> R.drawable.home_series
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val base = when (type) {
        ContentType.LIVE -> Color(0xFF09364D)
        ContentType.MOVIE -> Color(0xFF152657)
        ContentType.SERIES -> Color(0xFF372056)
    }
    Surface(onClick = open, modifier = modifier, shape = MaterialTheme.shapes.large, color = base, contentColor = Color.White) {
        Box(Modifier.heightIn(min = minHeight)) {
            val artwork = if (wide) Modifier.matchParentSize() else Modifier.align(Alignment.CenterEnd)
                .height(minHeight).width(minHeight * 1.8f)
            Box(artwork.scale(if (rtl) -1f else 1f, 1f)) {
                Image(painterResource(scene), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                    alignment = if (rtl) Alignment.CenterStart else Alignment.CenterEnd)
                val fade = if (wide) listOf(Color(0x77061024), Color.Transparent)
                    else listOf(base, base.copy(alpha = 0.32f), Color.Transparent)
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(fade)))
            }
            if (wide) {
                Icon(painterResource(type.symbol()), null, Modifier.align(Alignment.TopStart).padding(20.dp).size(34.dp))
            }
            Row(Modifier.align(if (wide) Alignment.BottomStart else Alignment.CenterStart)
                .padding(if (wide) 20.dp else 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!wide) Icon(painterResource(type.symbol()), null, Modifier.size(28.dp))
                Text(type.label(), Modifier.weight(1f), style = if (wide) MaterialTheme.typography.headlineMedium
                    else MaterialTheme.typography.headlineSmall)
                Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun ResumeTile(entry: WatchHistoryEntry, width: Dp, resume: (WatchTarget) -> Unit,
    modifier: Modifier = Modifier, rememberSelection: () -> Unit = {}) {
    val target = entry.target
    val progress = entry.progress
    var hiding by remember(entry.shelfKey) { mutableStateOf(false) }
    val hide = stringResource(R.string.library_hide)
    fun options() { rememberSelection(); hiding = true }
    if (hiding) HideResume(entry) { hiding = false }
    val colors = MaterialTheme.colorScheme
    Surface(modifier = modifier.width(width).titleActions({ resume(target) }, ::options, hide),
        color = colors.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_play),
                    stringResource(if (progress == null) R.string.play else R.string.resume_action), tint = colors.onPrimary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(target.item.title.ifBlank { stringResource(R.string.untitled) },
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val subtitle = target.episode?.let {
                    stringResource(if (progress == null) R.string.library_next else R.string.watch_continue_episode, it.season, it.number)
                } ?: stringResource(R.string.watch_resume_at, formatWatchTime(progress?.positionMs ?: 0))
                val duration = progress?.durationMs
                val secondary = if (width > 460.dp && progress != null && duration != null) subtitle + " · " +
                    stringResource(R.string.watch_remaining, formatWatchTime(duration - progress.positionMs)) else subtitle
                Text(secondary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (progress != null && duration != null && duration > 0) {
                    LinearProgressIndicator(progress = { (progress.positionMs.toFloat() / duration).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp), drawStopIndicator = {})
                }
            }
            if (!LocalTv.current) IconButton(onClick = ::options) {
                Icon(painterResource(R.drawable.ic_visibility_off), hide)
            }
        }
    }
}
