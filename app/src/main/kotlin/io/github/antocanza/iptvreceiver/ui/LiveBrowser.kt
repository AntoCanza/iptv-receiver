package io.github.antocanza.iptvreceiver.ui

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.ReceiverApplication
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.*
import io.github.antocanza.iptvreceiver.playback.ExoPlaybackEngine
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Both direct playback and the browser resolve a fallback through the same protected repository. */
internal fun livePlayer(app: ReceiverApplication, repository: CatalogRepository, session: Session,
    channel: CatalogItem, source: PlaybackSource, onStart: () -> Unit): ExoPlaybackEngine {
    val format = session.account.preferredLiveFormat
    return ExoPlaybackEngine(app, source, volumeLevelingEnabled = app.playbackPreferences.volumeLevelingEnabled.value,
        resolveLive = { ts -> repository.liveSources(session, channel, if (ts) "ts" else format) },
        canSwitchToTs = format == "m3u8" && session.account.liveFormats.any { it.trim().equals("ts", true) },
        onFirstPlayback = onStart)
}

@Composable
internal fun LiveBrowser(repository: CatalogRepository, session: Session, receiver: ReceiverViewModel,
    revision: Long, leave: () -> Unit, guide: (CatalogItem) -> Unit) {
    val app = LocalContext.current.applicationContext as ReceiverApplication
    val browser: LiveBrowserViewModel = viewModel(factory = viewModelFactory {
        initializer {
            LiveBrowserViewModel(repository, session) { channel, source ->
                PlaybackViewModel(livePlayer(app, repository, session, channel, source) {
                    receiver.recordWatch(WatchTarget(channel), session)
                }, landscape = false)
            }
        }
    })
    val state by browser.state.collectAsStateWithLifecycle()
    val selection = state.selection
    val tv = LocalTv.current
    val full = state.expanded || inPictureInPicture()
    val categories = rememberNavController()
    val saved = rememberSaveableStateHolder()
    fun tuneFromCatalog(channel: CatalogItem) {
        browser.tune(channel, receiver.channels)
    }
    fun back() {
        when {
            selection?.playback?.dismissChannels() == true -> Unit
            state.expanded -> browser.expand(false)
            categories.previousBackStackEntry != null -> categories.popBackStack()
            else -> { browser.stop(); leave() }
        }
    }
    fun openGuide(item: CatalogItem) {
        browser.stop()
        guide(item)
    }
    BackHandler(enabled = state.expanded, onBack = ::back)
    ScreenFrame(stringResource(R.string.live_tv), back = ::back, fullscreen = full, action = {
        ActionIcon(R.drawable.ic_star, stringResource(R.string.favourites)) {
            categories.navigate("saved") { launchSingleTop = true }
        }
    }) {
        BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            if (selection != null && key.keyCode == KeyEvent.KEYCODE_MEDIA_STOP) {
                if (key.action == KeyEvent.ACTION_DOWN) browser.stop()
                true
            } else false
        }) {
            val side = tv || maxWidth >= 660.dp || maxWidth > maxHeight
            val previewWidth = if (side) maxWidth * 0.53f else maxWidth
            val previewHeight = if (side) maxHeight else minOf(maxHeight * 0.57f, 450.dp)
            if (!full) {
                val listArea = when {
                    selection == null -> Modifier.fillMaxSize()
                    side -> Modifier.align(Alignment.TopStart).width(maxWidth - previewWidth).fillMaxHeight()
                    else -> Modifier.align(Alignment.BottomStart).fillMaxWidth().height(maxHeight - previewHeight)
                }
                Column(listArea) {
                    state.error?.let { Text(it.localized(), Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
                    saved.SaveableStateProvider("channels") {
                        NavHost(categories, startDestination = "groups") {
                            composable("groups") {
                                ChannelList(repository, session, null, revision, selection, ::tuneFromCatalog) {
                                    categories.navigate("channels/${Uri.encode(it)}")
                                }
                            }
                            composable("channels/{id}") { entry ->
                                ChannelList(repository, session, entry.arguments?.getString("id"), revision, selection,
                                    ::tuneFromCatalog, parent = { categories.popBackStack() }) {
                                    categories.navigate("channels/${Uri.encode(it)}")
                                }
                            }
                            composable("saved") {
                                LiveFavourites(repository, session.connection, revision, browser::tune,
                                    playingId = selection?.channel?.id)
                            }
                        }
                    }
                }
            }
            // Resize the same PlayerView. Neither expansion nor a change of category opens a second stream.
            if (selection != null) key(selection.channel.id) {
                val channel = selection.channel
                val panel = if (full) Modifier.fillMaxSize() else Modifier.align(Alignment.TopEnd)
                    .width(previewWidth).height(previewHeight).padding(horizontal = 10.dp, vertical = 4.dp)
                Column(panel) {
                    Box(if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().weight(0.54f)) {
                        PlaybackScreen(selection.playback, full, browser::expand, onGuide = { openGuide(channel) },
                            title = channel.title, leavePlayer = ::back, preview = !full,
                            target = WatchTarget(channel), repository = repository, connection = session.connection,
                            channels = selection.channels, previous = selection.previous,
                            onChannelsLoaded = { browser.channelsLoaded(selection.playback, it) },
                            onChannel = { browser.switchChannel(selection.playback, it) })
                    }
                    if (!full) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(channel.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            FavouriteButton(channel)
                            ActionIcon(R.drawable.ic_calendar, stringResource(R.string.tv_guide)) { openGuide(channel) }
                            ActionIcon(R.drawable.ic_close, stringResource(R.string.stop_playback)) { browser.stop() }
                        }
                        LiveSchedule(repository, session.connection, channel, revision, Modifier.fillMaxWidth().weight(0.46f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelList(repository: CatalogRepository, session: Session, group: String?, revision: Long,
    selection: LiveSelection?, tune: (CatalogItem) -> Unit, parent: (() -> Unit)? = null, openGroup: (String) -> Unit) {
    val catalog: CatalogViewModel = viewModel(key = "catalog:$revision", factory = viewModelFactory {
        initializer { CatalogViewModel(repository, session.connection, ContentType.LIVE, group) }
    })
    val state by catalog.state.collectAsStateWithLifecycle()
    CatalogScreen(state, ContentType.LIVE, catalog::load, catalog::setQuery, catalog::showAll, catalog::loadAllItems,
        openGroup, tune, playingId = selection?.channel?.id, parent = parent)
}

@Composable
internal fun LiveSchedule(repository: CatalogRepository, connection: ProviderConnection, channel: CatalogItem,
    revision: Long, modifier: Modifier) {
    val guide: PreviewGuideViewModel = viewModel(key = "preview:$revision", factory = viewModelFactory {
        initializer { PreviewGuideViewModel(repository, connection) }
    })
    key(channel.id) {
        var retry by remember { mutableIntStateOf(0) }
        val schedule = remember(guide, retry) { guide.schedule(channel) }
        val state by schedule.collectAsStateWithLifecycle(initialValue = GuideState())
        val locale = LocalConfiguration.current.locales[0]
        val zone = ZoneId.systemDefault()
        val time = remember(locale, zone) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone) }
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            when {
                state.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error != null -> TextButton(onClick = { retry++ }, modifier = Modifier.tvFocus()) {
                    Text(stringResource(R.string.guide_refresh))
                }
                state.programmes.isEmpty() -> Text(stringResource(R.string.guide_empty))
                else -> {
                    val current = unambiguousCurrentProgramme(state.programmes, state.asOfSeconds)
                    for (show in state.programmes) {
                        val onAir = show == current
                        val colors = MaterialTheme.colorScheme
                        val background = if (onAir) colors.primaryContainer else colors.surfaceContainer
                        Row(Modifier.fillMaxWidth().background(background, MaterialTheme.shapes.small)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (onAir) stringResource(R.string.guide_now) else time.format(Instant.ofEpochSecond(show.startsAtSeconds)),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (onAir) colors.primary else colors.onSurfaceVariant)
                            Text(show.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
