package io.github.antocanza.iptvreceiver.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.Programme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** In the same window and playback lifecycle as the video, including on narrow touch displays. */
@Composable
internal fun ChannelOverlay(
    browser: LiveChannels,
    panel: ChannelPanel,
    command: (ChannelAction) -> Unit,
    switch: (CatalogItem) -> Unit,
    guide: (() -> Unit)?,
) {
    BackHandler { browser.dismiss() }
    val tv = LocalTv.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f))
            .pointerInput(browser) { detectTapGestures { browser.dismiss() } })
        val wide = maxWidth >= 540.dp
        val area = if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width((maxWidth * 0.45f).coerceIn(310.dp, 460.dp))
            else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.7f)
        Surface(area, color = colors.surface.copy(alpha = 0.96f), contentColor = colors.onSurface) {
            Column(Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    if (browser.destination(ChannelAction.Down) != null) {
                        ActionIcon(R.drawable.ic_expand_more, stringResource(R.string.player_live_channel_down)) {
                            command(ChannelAction.Down)
                        }
                        ActionIcon(R.drawable.ic_expand_less, stringResource(R.string.player_live_channel_up)) {
                            command(ChannelAction.Up)
                        }
                    }
                    if (browser.destination(ChannelAction.Last) != null) {
                        ActionIcon(R.drawable.ic_history, stringResource(R.string.player_live_previous)) { command(ChannelAction.Last) }
                    }
                    if (guide != null) ActionIcon(R.drawable.ic_calendar, stringResource(R.string.tv_guide)) {
                        browser.dismiss()
                        guide()
                    }
                    ActionIcon(R.drawable.ic_close, stringResource(R.string.dismiss),
                        Modifier.tvInitialFocus(panel.rows.isEmpty() && !panel.failed)) { browser.dismiss() }
                }
                when {
                    panel.loading -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.player_live_loading), Modifier.padding(12.dp))
                    }
                    panel.failed -> {
                        Text(stringResource(R.string.player_live_channel_error), Modifier.padding(12.dp))
                        Button(onClick = { command(ChannelAction.List) }, modifier = Modifier.tvInitialFocus().tvFocus()) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                    panel.rows.isEmpty() -> Text(stringResource(R.string.player_live_no_channels), Modifier.padding(12.dp))
                    else -> {
                        MiniSchedule(panel)
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        val initial = remember(panel.rows) {
                            panel.rows.indexOfFirst { it.id == panel.highlighted?.id }.coerceAtLeast(0)
                        }
                        val list = rememberLazyListState(initialFirstVisibleItemIndex = initial)
                        var entering by remember { mutableStateOf(tv) }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                            verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 10.dp)) {
                            itemsIndexed(panel.rows, key = { _, item -> item.id }) { index, item ->
                                val current = item.id == browser.playing.id
                                val highlighted = item.id == panel.highlighted?.id
                                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(if (highlighted) colors.secondaryContainer else colors.surfaceContainer)
                                    .semantics { selected = current }
                                    .tvFocus().onFocusChanged {
                                        if (tv && it.isFocused) {
                                            entering = false
                                            browser.highlight(item)
                                        }
                                    }.tvInitialFocus(entering && index == initial)
                                    .clickable(role = Role.Button) {
                                        browser.dismiss()
                                        if (!current) switch(item)
                                    }.padding(start = 12.dp, end = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (current) Icon(painterResource(R.drawable.ic_live_tv), stringResource(R.string.live_tv),
                                        tint = colors.primary, modifier = Modifier.size(20.dp))
                                    Text(item.title.ifBlank { stringResource(R.string.untitled) }, Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (!tv) ActionIcon(R.drawable.ic_calendar, stringResource(R.string.guide_upcoming),
                                        selected = highlighted) { browser.highlight(item) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniSchedule(panel: ChannelPanel) {
    val locale = LocalConfiguration.current.locales[0]
    val time = remember(locale) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(ZoneId.systemDefault()) }
    val schedule = panel.schedule
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(panel.highlighted?.title.orEmpty().ifBlank { stringResource(R.string.player_live_list) },
            color = colors.primary, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (schedule == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (schedule.current == null && schedule.next == null) {
            Text(stringResource(R.string.player_live_no_schedule), style = MaterialTheme.typography.bodyMedium)
        } else {
            @Composable fun programme(label: String, entry: Programme) {
                val start = time.format(Instant.ofEpochSecond(entry.startsAtSeconds))
                val title = entry.title.ifBlank { stringResource(R.string.untitled) }
                Text("$label · $start · $title", style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            schedule.current?.let { programme(stringResource(R.string.guide_now), it) }
            schedule.next?.let { programme(stringResource(R.string.player_live_next), it) }
        }
    }
}
