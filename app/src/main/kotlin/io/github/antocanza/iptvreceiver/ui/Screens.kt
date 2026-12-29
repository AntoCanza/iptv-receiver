package io.github.antocanza.iptvreceiver.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import android.net.Uri
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.ReceiverApplication
import io.github.antocanza.iptvreceiver.data.ParentalCatalogRepository
import io.github.antocanza.iptvreceiver.data.Favourites
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import io.github.antocanza.iptvreceiver.model.preferredLiveFormat
import io.github.antocanza.iptvreceiver.playback.ExoPlaybackEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation

@Composable
fun ReceiverNavigation(repository: CatalogRepository, session: Session, model: ReceiverViewModel, openDownloads: (Boolean) -> Unit = {}) {
    val navigation = rememberNavController()
    val tv = LocalTv.current
    val container = LocalContext.current.applicationContext as ReceiverApplication
    val favourites = remember(session) {
        Favourites(container.getSharedPreferences("favourites", android.content.Context.MODE_PRIVATE), session.connection)
    }
    val policy by container.parentalControls.policy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var resolvingPlayback by remember { mutableStateOf(false) }
    var playbackError by remember { mutableStateOf<FailureReason?>(null) }
    var resumeRequest by remember { mutableStateOf<ResumeRequest?>(null) }
    val currentEntry by navigation.currentBackStackEntryAsState()
    val browsingLive = currentEntry?.arguments?.getString("type") == ContentType.LIVE.name
    SubscriptionReminder(model, session, allowed = currentEntry?.destination?.route != "player" && !browsingLive &&
        resumeRequest == null && !resolvingPlayback)
    suspend fun openPlayback(target: WatchTarget, resolve: () -> PlaybackSource, position: Long, restart: Boolean = false) {
        if (repository is ParentalCatalogRepository) repository.authorizeEpisode(session.connection, target)
        val source = resolve()
        model.preparePlayback(source, target, position)
        if (restart) model.restartProgress(target, session)
        // Choosing another stream from an in-player guide must release the old player.
        val replacing = tv && navigation.currentDestination?.route == "guide/{id}" &&
            navigation.previousBackStackEntry?.destination?.route == "player"
        navigation.navigate("player") {
            if (replacing) popUpTo("player") { inclusive = true }
            launchSingleTop = true
        }
    }
    fun launchPlayback(target: WatchTarget, resolve: () -> PlaybackSource, position: Long, restart: Boolean = false) {
        if (resolvingPlayback) return
        resolvingPlayback = true
        scope.launch {
            try {
                openPlayback(target, resolve, position, restart)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { playbackError = safeMessage(error) }
            finally { resolvingPlayback = false }
        }
    }
    fun startPlayback(target: WatchTarget, resolve: () -> PlaybackSource) {
        if (resolvingPlayback || resumeRequest != null) return
        playbackError = null
        resolvingPlayback = true
        scope.launch {
            try {
                if (repository is ParentalCatalogRepository) repository.authorizeEpisode(session.connection, target)
                val progress = model.resumeProgress(target, session)
                if (progress?.canResume == true) resumeRequest = ResumeRequest(target, progress, resolve)
                else openPlayback(target, resolve, 0)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { playbackError = safeMessage(error) }
            finally { resolvingPlayback = false }
        }
    }
    fun playFromDetails(target: WatchTarget, restart: Boolean, resolve: () -> PlaybackSource) {
        if (resolvingPlayback || resumeRequest != null) return
        playbackError = null
        resolvingPlayback = true
        scope.launch {
            try {
                if (repository is ParentalCatalogRepository) repository.authorizeEpisode(session.connection, target)
                val progress = model.resumeProgress(target, session)
                openPlayback(target, resolve, if (!restart && progress?.canResume == true) progress.positionMs else 0,
                    restart = restart || progress?.completed == true)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { playbackError = safeMessage(error) }
            finally { resolvingPlayback = false }
        }
    }
    fun historySource(target: WatchTarget): PlaybackSource =
        target.episode?.let { repository.episodeStream(session.connection, it) }
            ?: repository.stream(session.connection, target.item, liveFormat(session))
    fun openItem(item: CatalogItem) {
        if (item.type == ContentType.LIVE) startPlayback(WatchTarget(item)) {
            repository.stream(session.connection, item, liveFormat(session))
        } else {
            model.select(item)
            navigation.navigate("details/${item.type.name}/${Uri.encode(item.id)}") { launchSingleTop = true }
        }
    }
    resumeRequest?.let { request ->
        ResumeDialog(request.progress, cancel = { resumeRequest = null }, resume = {
            resumeRequest = null; launchPlayback(request.target, request.resolve, request.progress.positionMs)
        }, restart = { resumeRequest = null; launchPlayback(request.target, request.resolve, 0, restart = true) })
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (resolvingPlayback) LinearProgressIndicator(Modifier.fillMaxWidth().statusBarsPadding())
        playbackError?.let { message ->
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(message.localized(), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { playbackError = null }, modifier = Modifier.tvFocus().tvInitialFocus()) { Text(stringResource(R.string.dismiss)) }
            }
        }
        NavHost(navigation, startDestination = "home", modifier = Modifier.weight(1f),
            enterTransition = { fadeIn(tween(190)) }, exitTransition = { fadeOut(tween(130)) }) {
            composable("home") {
                val history by model.history.collectAsStateWithLifecycle()
                RefreshWatchHistory(model)
                HomeScreen(session.connection.name, history,
                    browse = { navigation.navigate("browse/${it.name}/root") { launchSingleTop = true } },
                    search = { navigation.navigate("search") { launchSingleTop = true } },
                    settings = { navigation.navigate("settings") { launchSingleTop = true } },
                    guide = { navigation.navigate("guide_browse/root") { launchSingleTop = true } },
                    openHistory = { navigation.navigate("history") { launchSingleTop = true } },
                    downloads = { openDownloads(false) },
                    favourites = { navigation.navigate("favourites") { launchSingleTop = true } },
                    resume = { target -> playFromDetails(target, restart = false) { historySource(target) } })
            }
            composable("favourites") {
                ScreenFrame(stringResource(R.string.favourites), back = { navigation.popBackStack() }) {
                    FavouritesScreen(repository, session.connection, favourites, policy.revision, false, ::openItem)
                }
            }
            composable("search") {
                key(policy.revision) {
                    val search: LibrarySearchViewModel = viewModel(key = "search:${policy.revision}", factory = viewModelFactory {
                        initializer { LibrarySearchViewModel(repository, session.connection) }
                    })
                    LibrarySearchScreen(search, back = { navigation.popBackStack() }, openItem = ::openItem)
                }
            }
            composable("settings") {
                val volumeLeveling by container.playbackPreferences.volumeLevelingEnabled.collectAsStateWithLifecycle()
                ScreenFrame(stringResource(R.string.settings), back = { navigation.popBackStack() }) {
                    SettingsScreen(account = { navigation.navigate("settings/account") }, server = { navigation.navigate("settings/server") },
                        parental = { navigation.navigate("settings/parental") }, viewing = { navigation.navigate("settings/viewing") },
                        downloads = { openDownloads(true) }, volumeLevelingEnabled = volumeLeveling,
                        onVolumeLevelingChange = container.playbackPreferences::setVolumeLevelingEnabled)
                }
            }
            composable("settings/viewing") {
                val state by model.viewingData.collectAsStateWithLifecycle()
                ScreenFrame(stringResource(R.string.watch_storage_title), back = { navigation.popBackStack() }) {
                    ViewingDataSettingsScreen(state, model::clearViewingData)
                }
            }
            composable("settings/account") {
                ScreenFrame(stringResource(R.string.settings_account), back = { navigation.popBackStack() }) {
                    AccountSettingsScreen(session, model::signOut)
                }
            }
            composable("settings/server") {
                ScreenFrame(stringResource(R.string.settings_server), back = { navigation.popBackStack() }) {
                    ServerSettingsScreen(session)
                }
            }
            composable("settings/parental") {
                val parental: ParentalControlViewModel = viewModel(factory = viewModelFactory {
                    initializer { ParentalControlViewModel(container.parentalControls, container.unfilteredRepository, session.connection) }
                })
                ScreenFrame(stringResource(R.string.parental_controls), back = { navigation.popBackStack() }) {
                    ParentalControlScreen(parental, session)
                }
            }
            composable("history") {
                val history by model.history.collectAsStateWithLifecycle()
                RefreshWatchHistory(model)
                ScreenFrame(stringResource(R.string.watch_history), back = { navigation.popBackStack() }) {
                    WatchHistoryScreen(history, retry = { model.refreshHistory() }, play = { target ->
                        startPlayback(target) { historySource(target) }
                    }, details = { openItem(it.item) }, loadMore = model::loadMoreHistory)
                }
            }
            composable("browse/{type}/{category}") { entry ->
                val type = ContentType.valueOf(checkNotNull(entry.arguments?.getString("type")))
                if (type == ContentType.LIVE) {
                    LiveBrowser(repository, session, model, favourites, policy.revision, leave = { navigation.popBackStack() }) {
                        model.select(it)
                        navigation.navigate("guide/${Uri.encode(it.id)}")
                    }
                    return@composable
                }
                val categoryId = entry.arguments?.getString("category")?.takeUnless { it == "root" }
                val browser: CatalogViewModel = viewModel(key = "catalog:${policy.revision}", factory = viewModelFactory {
                    initializer { CatalogViewModel(repository, session.connection, type, categoryId) }
                })
                val state by browser.state.collectAsStateWithLifecycle()
                ScreenFrame(state.title.ifBlank { type.label() }, back = { navigation.popBackStack() }) {
                    CatalogScreen(state, type, browser::load,
                        queryChanged = browser::setQuery, showAll = browser::showAll,
                        retryItems = browser::loadAllItems,
                        openCategory = { navigation.navigate("browse/${type.name}/${Uri.encode(it)}") },
                        openItem = ::openItem)
                }
            }
            composable("guide_browse/{category}") { entry ->
                val category = entry.arguments?.getString("category")?.takeUnless { it == "root" }
                val browser: CatalogViewModel = viewModel(key = "guide-catalog:${policy.revision}", factory = viewModelFactory {
                    initializer { CatalogViewModel(repository, session.connection, ContentType.LIVE, category) }
                })
                val state by browser.state.collectAsStateWithLifecycle()
                ScreenFrame(state.title.ifBlank { stringResource(R.string.tv_guide) }, back = { navigation.popBackStack() }) {
                    var highlighted by remember(browser) { mutableStateOf<CatalogItem?>(null) }
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            CatalogScreen(state, ContentType.LIVE, browser::load, browser::setQuery, browser::showAll, browser::loadAllItems,
                                openCategory = { navigation.navigate("guide_browse/${Uri.encode(it)}") },
                                openItem = { model.select(it); navigation.navigate("guide/${Uri.encode(it.id)}") },
                                highlight = { highlighted = it })
                        }
                        if (tv) highlighted?.let { channel ->
                            Column(Modifier.fillMaxWidth(0.38f).padding(12.dp)) {
                                Text(channel.title, style = MaterialTheme.typography.titleLarge, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(12.dp))
                                LiveSchedule(repository, session.connection, channel, policy.revision, Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }
            composable("guide/{id}") {
                val item = model.selectedItem?.takeIf { it.type == ContentType.LIVE }
                ScreenFrame(item?.title ?: stringResource(R.string.tv_guide), back = { navigation.popBackStack() },
                    action = { if (item != null) FavouriteButton(favourites, item) }) {
                    if (item != null) {
                        val guide: GuideViewModel = viewModel(key = "guide:${policy.revision}", factory = viewModelFactory {
                            initializer { GuideViewModel(repository, session.connection, item) }
                        })
                        ProgrammeGuideScreen(guide, item,
                            watchLive = { startPlayback(WatchTarget(item)) { repository.stream(session.connection, item, liveFormat(session)) } },
                            replay = { programme -> startPlayback(WatchTarget(item)) { repository.catchupStream(session.connection, item, programme) } })
                    } else Text(stringResource(R.string.select_title), Modifier.padding(24.dp))
                }
            }
            composable("details/{type}/{id}") {
                val item = model.selectedItem
                if (item != null) {
                    val details: DetailsViewModel = viewModel(key = "details:${policy.revision}", factory = viewModelFactory {
                        initializer { DetailsViewModel(repository, session.connection, item, container.playbackProgressStore) }
                    })
                    val state by details.state.collectAsStateWithLifecycle()
                    val progress by details.progress.collectAsStateWithLifecycle()
                    val revision by model.progressRevision.collectAsStateWithLifecycle()
                    val owner = LocalLifecycleOwner.current
                    LaunchedEffect(details, owner, revision) {
                        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { details.refreshProgress()?.join(); awaitCancellation() }
                    }
                    ScreenFrame((state.movie?.item?.title ?: state.series?.title ?: item.title)
                        .ifBlank { stringResource(R.string.untitled) }, back = { navigation.popBackStack() },
                        action = { FavouriteButton(favourites, item) }) {
                        val downloads: DownloadsViewModel = viewModel(factory = viewModelFactory { initializer { DownloadsViewModel(container.downloads) } })
                        val downloaded by container.downloads.store.entries.collectAsStateWithLifecycle()
                        val downloadState by downloads.state.collectAsStateWithLifecycle()
                        Column(Modifier.fillMaxSize()) {
                            if (downloadState.failed) Text(stringResource(R.string.download_action_error), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                            Box(Modifier.weight(1f)) { DetailsScreen(state, item, details::load,
                                playMovie = { movie, restart -> playFromDetails(WatchTarget(movie), restart) { repository.stream(session.connection, movie) } },
                                playEpisode = { episode, restart -> playFromDetails(WatchTarget(item, episode), restart) { repository.episodeStream(session.connection, episode) } },
                                progress = progress, retryProgress = { details.refreshProgress() }, setWatched = details::setWatched,
                                download = { target -> downloads.enqueue(session.connection, target, repository) },
                                downloaded = downloaded.filter { it.account == io.github.antocanza.iptvreceiver.data.accountKey(session.connection) }.map { it.target.key }.toSet(),
                                downloadBusy = downloadState.busy,
                                openDownloads = { openDownloads(false) }) }
                        }
                    }
                } else ScreenFrame(stringResource(R.string.app_name), back = { navigation.popBackStack() }) {
                    Text(stringResource(R.string.select_title), Modifier.padding(24.dp))
                }
            }
            composable("player") { entry ->
                val source = model.playbackSource
                if (source != null) {
                    val activity = LocalActivity.current
                    val context = LocalContext.current.applicationContext
                    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                    val target = model.watchTarget
                    val playback: PlaybackViewModel = viewModel(factory = viewModelFactory {
                        initializer {
                            val started: () -> Unit = { if (target != null) model.recordWatch(target, session) }
                            val engine = if (source.isLive && target != null) {
                                livePlayer(container, repository, session, target.item, source, started)
                            } else ExoPlaybackEngine(context, source,
                                volumeLevelingEnabled = container.playbackPreferences.volumeLevelingEnabled.value,
                                onFirstPlayback = started)
                            PlaybackViewModel(engine, landscape, startPositionMs = model.playbackStartMs,
                                onProgress = if (target != null && target.item.type != ContentType.LIVE) { progress ->
                                    model.recordProgress(target, session, progress, source)
                                } else null)
                        }
                    })
                    val requestedFullscreen by playback.fullscreen.collectAsStateWithLifecycle()
                    val fullscreen = tv || requestedFullscreen
                    if (tv) LaunchedEffect(playback, entry) {
                        entry.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            if (entry.savedStateHandle.remove<Boolean>("resumeAfterGuide") == true) {
                                playback.player.play()
                            }
                            awaitCancellation()
                        }
                    }
                    val inPip = inPictureInPicture()
                    LaunchedEffect(landscape, inPip) { if (!inPip) playback.onOrientationChanged(landscape) }
                    fun changeFullscreen(enabled: Boolean) {
                        playback.setFullscreen(enabled)
                        activity?.requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    BackHandler(enabled = fullscreen && !tv) { changeFullscreen(false) }
                    ScreenFrame(source.title.ifBlank { stringResource(R.string.untitled) },
                        back = { navigation.popBackStack() }, showLanguage = false, fullscreen = fullscreen) {
                        PlaybackScreen(playback, fullscreen, ::changeFullscreen, title = source.title,
                            leavePlayer = { navigation.popBackStack() }, onGuide = target?.item
                            ?.takeIf { it.type == ContentType.LIVE }?.let { channel -> {
                                model.select(channel)
                                if (navigation.previousBackStackEntry?.destination?.route == "guide/{id}") navigation.popBackStack()
                                else {
                                    if (tv) {
                                        entry.savedStateHandle["resumeAfterGuide"] = playback.player.playWhenReady
                                        playback.pause()
                                    }
                                    navigation.navigate("guide/${Uri.encode(channel.id)}") {
                                        if (!tv) popUpTo("player") { inclusive = true }
                                    }
                                }
                            } })
                    }
                } else ScreenFrame(stringResource(R.string.app_name), back = { navigation.popBackStack() }) {
                    Text(stringResource(R.string.select_title_play), Modifier.padding(24.dp))
                }
            }
        }
    }
}

private fun liveFormat(session: Session): String = session.account.preferredLiveFormat

@Composable
internal fun ScreenFrame(title: String, back: (() -> Unit)? = null, showLanguage: Boolean = false, fullscreen: Boolean = false,
    action: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val immersive = fullscreen || inPictureInPicture()
    Scaffold(contentWindowInsets = if (immersive) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
        if (!immersive) Column {
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).padding(horizontal = 12.dp).heightIn(min = 60.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (back != null) IconButton(onClick = back, modifier = Modifier.tvFocus()) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                }
                if (showLanguage) ReceiverBrand(Modifier.padding(start = 4.dp).size(34.dp))
                Text(title, Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showLanguage) LanguageSelector()
                action()
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }
    }) { padding -> Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) { content() } }
}

@Composable
internal fun Loading() { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }

@Composable
internal fun ErrorState(message: FailureReason, retry: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        PreferenceIcon(R.drawable.ic_info, MaterialTheme.colorScheme.error)
        Text(message.localized(), Modifier.widthIn(max = 440.dp), textAlign = TextAlign.Center)
        Button(onClick = retry, modifier = Modifier.tvFocus().tvInitialFocus()) {
            Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.retry))
        }
    }
}

@Composable
internal fun ContentType.label(): String = stringResource(when (this) {
    ContentType.LIVE -> R.string.live_tv
    ContentType.MOVIE -> R.string.movies
    ContentType.SERIES -> R.string.series
})
