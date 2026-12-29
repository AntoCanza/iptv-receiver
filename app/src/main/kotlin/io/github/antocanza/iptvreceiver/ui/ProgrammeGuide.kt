package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.ParentalCatalogRepository
import io.github.antocanza.iptvreceiver.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

data class GuideState(val busy: Boolean = true, val programmes: List<Programme> = emptyList(), val error: FailureReason? = null,
    val channel: CatalogItem? = null, val asOfSeconds: Long = 0)

class GuideViewModel(private val repository: CatalogRepository, private val connection: ProviderConnection,
    private val channel: CatalogItem) : ViewModel() {
    private val mutableState = MutableStateFlow(GuideState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    init { load() }
    fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            mutableState.value = GuideState()
            try {
                // History intentionally omits provider capabilities; refresh the channel before offering archives.
                val current = if (repository is ParentalCatalogRepository) repository.authorize(connection, channel)
                    else repository.items(connection, ContentType.LIVE, channel.categoryId).firstOrNull { it.id == channel.id }
                        ?: throw ProviderException(FailureReason.UNAVAILABLE)
                mutableState.value = GuideState(false, repository.guide(connection, current), channel = current)
            }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { mutableState.value = GuideState(busy = false, error = safeMessage(error)) }
        }
    }
}

/** Group by the viewer's date while preserving the original programme for catch-up requests. */
internal fun guideDays(programmes: List<Programme>, showPast: Boolean, now: Long, query: String,
    zone: ZoneId): Map<LocalDate, List<Programme>> {
    val search = query.trim()
    return programmes.filter { (if (showPast) it.endsAtSeconds <= now else it.endsAtSeconds > now) &&
        (search.isEmpty() || it.title.contains(search, ignoreCase = true)) }
        .let { if (showPast) it.sortedByDescending(Programme::startsAtSeconds) else it }
        .groupBy { Instant.ofEpochSecond(it.startsAtSeconds).atZone(zone).toLocalDate() }
}

@Composable
fun ProgrammeGuideScreen(model: GuideViewModel, channel: CatalogItem, watchLive: () -> Unit, replay: (Programme) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) { while (isActive) { now = System.currentTimeMillis() / 1000; delay(30_000) } }
    var showPast by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val locale = LocalConfiguration.current.locales[0]
    val zone = ZoneId.systemDefault()
    val date = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    val time = remember(locale, zone) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone) }
    val schedule = remember(state.programmes, showPast, now, query, zone) {
        guideDays(state.programmes, showPast, now, query, zone)
    }
    val conflicting = remember(state.programmes) { hasProgrammeOverlaps(state.programmes) }
    val current = remember(state.programmes, now) { unambiguousCurrentProgramme(state.programmes, now) }
    val list = rememberSaveable(query, showPast, saver = LazyListState.Saver) { LazyListState() }
    val tv = LocalTv.current
    // Keep the programme alongside the existing saved scroll position. A title can air more than once.
    var lastProgramme by rememberSaveable(query, showPast) { mutableStateOf<String?>(null) }
    var liveShortcut by rememberSaveable(query, showPast) { mutableStateOf(false) }
    var entering by remember { mutableStateOf(tv) }
    val initialLive = entering && !state.busy && state.error == null && (liveShortcut || schedule.isEmpty())
    val initialProgramme = if (entering && !initialLive && schedule.isNotEmpty()) {
        schedule.values.asSequence().flatten().firstOrNull { it.guideKey() == lastProgramme }
            ?: schedule.values.first().first()
    } else null
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun finishSearch() {
        keyboard?.hide()
        if (!tv) focus.clearFocus()
    }
    val density = LocalDensity.current
    val inlineTools = density.fontScale > 1.4f || with(density) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val wide = maxWidth >= 780.dp && density.fontScale <= 1.3f
        val expandedRows = maxWidth >= 590.dp && density.fontScale <= 1.3f
        val inset = if (wide) 20.dp else 12.dp
        // A replay can last long enough for the day headers and rows above it to change.
        // A focus request inside an off-screen lazy row cannot run until the row is composed.
        LaunchedEffect(list, initialProgramme, initialLive, inlineTools, wide, conflicting) {
            val key: String
            var index = 0
            if (initialProgramme != null) {
                key = initialProgramme.guideKey()
                if (inlineTools) index++
                if (!wide) index++
                if (conflicting) index++
                for (day in schedule.values) {
                    index++ // Day header
                    val slot = day.indexOf(initialProgramme)
                    if (slot >= 0) {
                        index += slot
                        break
                    }
                    index += day.size
                }
            } else if (initialLive && (!wide || inlineTools)) {
                key = if (wide) "tools" else "navigation"
                if (!wide && inlineTools) index++
            } else return@LaunchedEffect
            val layout = snapshotFlow { list.layoutInfo }.first { it.totalItemsCount > index }
            if (layout.visibleItemsInfo.none { it.key == key }) list.scrollToItem(index)
        }
        val tabs: @Composable (Modifier) -> Unit = { modifier ->
            BrowseTabs(stringResource(R.string.guide_upcoming), stringResource(R.string.guide_show_past),
                showPast, modifier) { finishSearch(); showPast = it }
        }
        val live: @Composable (Modifier) -> Unit = { modifier ->
            WatchLiveButton(modifier.tvInitialFocus(initialLive).onFocusChanged {
                if (it.isFocused) entering = false
            }) {
                liveShortcut = true
                finishSearch()
                watchLive()
            }
        }
        val tools: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BrowseSearchField(query, { entering = false; query = it }, stringResource(R.string.guide_search), Modifier.weight(1f))
                if (wide) {
                    tabs(Modifier.weight(1.1f))
                    live(Modifier.widthIn(max = 180.dp))
                }
                ActionIcon(R.drawable.ic_refresh, stringResource(R.string.guide_refresh)) { finishSearch(); model.load() }
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (!inlineTools) Box(Modifier.padding(horizontal = inset, vertical = 4.dp)) { tools() }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list,
                contentPadding = PaddingValues(start = inset, end = inset, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (inlineTools) item(key = "tools") { tools() }
                if (!wide) item(key = "navigation") {
                    if (expandedRows) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            tabs(Modifier.weight(1f))
                            live(Modifier.widthIn(max = 180.dp))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            tabs(Modifier.fillMaxWidth())
                            live(Modifier.fillMaxWidth())
                        }
                    }
                }
                if (state.busy) item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                state.error?.let { failure -> item(key = "error") {
                    Text(failure.localized(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = model::load, modifier = Modifier.tvInitialFocus().tvFocus()) {
                        Text(stringResource(R.string.retry))
                    }
                } }
                if (conflicting) item(key = "schedule-conflict") {
                    Text(stringResource(R.string.guide_schedule_conflict), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!state.busy && state.error == null && schedule.isEmpty()) item(key = "empty") {
                    Text(stringResource(R.string.guide_empty), Modifier.padding(vertical = 20.dp))
                }
                schedule.forEach { (day, programmes) ->
                    item(key = "day:$day") {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                            Text(date.format(day), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.secondary)
                            HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    items(programmes, key = { it.guideKey() }) { programme ->
                        val target = if (tv) Modifier.tvInitialFocus(programme == initialProgramme).onFocusChanged {
                            if (it.isFocused) {
                                entering = false
                                liveShortcut = false
                                lastProgramme = programme.guideKey()
                            }
                        }.tvFocus() else Modifier
                        ProgrammeCard(programme, time, expandedRows, now, programme == current,
                            programme.canReplay(state.channel ?: channel, now), target, watchLive) {
                            finishSearch()
                            replay(programme)
                        }
                    }
                }
            }
        }
    }
}

private fun Programme.guideKey() = "$startsAtSeconds:$endsAtSeconds"

@Composable
private fun WatchLiveButton(modifier: Modifier, watchLive: () -> Unit) {
    Button(onClick = watchLive, modifier = modifier.heightIn(min = 48.dp).tvFocus()) {
        Icon(painterResource(R.drawable.ic_play), null, Modifier.size(20.dp))
        Text(stringResource(R.string.guide_watch_live), Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun ProgrammeCard(programme: Programme, time: DateTimeFormatter, wide: Boolean,
    now: Long, current: Boolean, canReplay: Boolean, modifier: Modifier, watchLive: () -> Unit, replay: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val times = time.format(Instant.ofEpochSecond(programme.startsAtSeconds)) + " – " +
        time.format(Instant.ofEpochSecond(programme.endsAtSeconds))
    val clock: @Composable () -> Unit = {
        Text(times, style = MaterialTheme.typography.labelLarge, color = if (current) colors.primary else colors.onSurfaceVariant)
        if (current) {
            Text(stringResource(R.string.guide_now), style = MaterialTheme.typography.titleSmall, color = colors.primary)
            LinearProgressIndicator(progress = {
                ((now - programme.startsAtSeconds).toFloat() / (programme.endsAtSeconds - programme.startsAtSeconds)).coerceIn(0f, 1f)
            }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (LocalTv.current) {
        TvProgrammeCard(programme, modifier, times, clock, current, canReplay, watchLive, replay)
        return
    }
    val replayAction: @Composable () -> Unit = {
        if (canReplay) {
            val label = stringResource(R.string.guide_replay)
            val description = stringResource(R.string.action_for_title, label, programme.title)
            FilledTonalButton(onClick = replay, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.widthIn(max = 194.dp).heightIn(min = 48.dp).semantics { contentDescription = description }) {
                Icon(painterResource(R.drawable.ic_play), null, Modifier.size(18.dp))
                Text(label, Modifier.padding(start = 6.dp))
            }
        }
    }
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        border = if (current) BorderStroke(1.dp, colors.primary) else null,
        colors = CardDefaults.cardColors(containerColor = if (current) colors.surfaceContainerHigh else colors.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (wide) Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { clock() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!wide) clock()
                Text(programme.title.ifBlank { stringResource(R.string.untitled) }, style = MaterialTheme.typography.titleMedium)
                if (!wide) replayAction()
                if (programme.description.isNotBlank()) Synopsis(programme.description, collapsedLines = 2)
            }
            if (wide) replayAction()
        }
    }
}

/** Every programme is a D-pad stop, even if the provider offers neither replay nor a description. */
@Composable
private fun TvProgrammeCard(programme: Programme, modifier: Modifier, times: String, clock: @Composable () -> Unit,
    current: Boolean, canReplay: Boolean, watchLive: () -> Unit, replay: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val title = programme.title.ifBlank { stringResource(R.string.untitled) }
    val hasInfo = programme.description.isNotBlank()
    var details by remember { mutableStateOf(false) }
    val playLabel = when {
        canReplay -> stringResource(R.string.guide_replay)
        current -> stringResource(R.string.guide_watch_live)
        else -> null
    }
    val action = when {
        canReplay -> modifier.clickable(onClick = replay)
        current -> modifier.clickable(onClick = watchLive)
        hasInfo -> modifier.clickable { details = true }
        else -> modifier.focusable()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(Modifier.weight(1f).then(action), shape = MaterialTheme.shapes.medium,
            color = if (current) colors.surfaceContainerHigh else colors.surfaceContainer) {
            Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(140.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { clock() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (hasInfo) Text(programme.description, style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (playLabel != null) {
                    Icon(painterResource(R.drawable.ic_play), null, tint = colors.primary)
                    Text(playLabel, Modifier.widthIn(max = 150.dp), style = MaterialTheme.typography.labelLarge,
                        color = colors.primary)
                } else if (hasInfo) {
                    Icon(painterResource(R.drawable.ic_info), stringResource(R.string.watch_history_details))
                }
            }
        }
        // Keep a separate route to the full synopsis when OK on the row starts a stream.
        if (hasInfo && playLabel != null) {
            ActionIcon(R.drawable.ic_info, stringResource(R.string.action_for_title,
                stringResource(R.string.watch_history_details), title)) { details = true }
        }
    }
    if (details) {
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        AlertDialog(onDismissRequest = { details = false }, title = {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }, text = {
            Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(times, color = colors.primary)
                Text(programme.description)
            }
        }, confirmButton = {
            TextButton(onClick = { details = false }, modifier = Modifier.tvInitialFocus().tvFocus().onPreviewKeyEvent {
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
}
