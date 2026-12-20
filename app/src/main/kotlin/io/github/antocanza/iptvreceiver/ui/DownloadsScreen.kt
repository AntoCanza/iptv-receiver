package io.github.antocanza.iptvreceiver.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.ReceiverApplication
import io.github.antocanza.iptvreceiver.data.DownloadEntry
import io.github.antocanza.iptvreceiver.data.DownloadFailure
import io.github.antocanza.iptvreceiver.data.DownloadStatus
import io.github.antocanza.iptvreceiver.data.PlaybackProgress
import io.github.antocanza.iptvreceiver.data.ParentalPolicy
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.data.downloadExtension
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import io.github.antocanza.iptvreceiver.playback.ExoPlaybackEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

@Composable
internal fun DownloadAction(target: WatchTarget, downloaded: Set<List<String>>, busy: Boolean,
    download: (WatchTarget) -> Unit, openDownloads: () -> Unit, compact: Boolean = false) {
    if (downloadExtension(target) == null) {
        Text(stringResource(R.string.download_unsupported), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val saved = target.key in downloaded
    val icon = if (saved) R.drawable.ic_check_circle else R.drawable.ic_download
    val label = stringResource(if (saved) R.string.download_saved else R.string.download_action)
    val description = stringResource(R.string.action_for_title, label, target.episode?.title ?: target.item.title)
    val action = { if (saved) openDownloads() else download(target) }
    if (compact) {
        if (busy) IconButton(onClick = action, enabled = false, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(icon), contentDescription = description)
        } else ActionIcon(icon, description, onClick = action)
    } else TextButton(onClick = action, enabled = !busy, modifier = Modifier.semantics { contentDescription = description }) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
        Text(label, Modifier.padding(start = 8.dp))
    }
}

@Composable
internal fun DownloadsNavigation(container: ReceiverApplication, initial: String, session: Session?,
    openListRequest: Int = 0, back: () -> Unit) {
    val navigation = rememberNavController()
    var handledOpenRequest by remember { mutableStateOf(openListRequest) }
    LaunchedEffect(openListRequest) {
        if (handledOpenRequest != openListRequest) {
            handledOpenRequest = openListRequest
            navigation.navigate("downloads") {
                popUpTo(navigation.graph.id)
                launchSingleTop = true
            }
        }
    }
    val model: DownloadsViewModel = viewModel(key = "downloads", factory = viewModelFactory { initializer { DownloadsViewModel(container.downloads) } })
    val state by model.state.collectAsStateWithLifecycle()
    val entries by container.downloads.store.entries.collectAsStateWithLifecycle()
    val account by container.downloads.account.collectAsStateWithLifecycle()
    val policy by container.parentalControls.policy.collectAsStateWithLifecycle()
    val persistenceFailed by container.downloads.persistenceFailed.collectAsStateWithLifecycle()
    val current by navigation.currentBackStackEntryAsState()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, account) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { model.refresh(); awaitCancellation() }
    }
    LaunchedEffect(policy.revision, account) {
        val id = current?.arguments?.getString("id")
        if (id != null && entries.none { it.id == id && it.account == account && it.allowed(policy) }) navigation.popBackStack()
    }
    BackHandler { if (!navigation.popBackStack()) back() }
    Column(Modifier.fillMaxSize()) {
        NavHost(navigation, startDestination = initial, modifier = Modifier.weight(1f)) {
            composable("downloads") {
                val settings = { navigation.navigate("download_settings") { launchSingleTop = true } }
                ScreenFrame(stringResource(R.string.downloads), back = back, action = {
                    ActionIcon(R.drawable.ic_settings, stringResource(R.string.settings), onClick = settings)
                }) {
                    DownloadsList(entries.filter { it.account == account }.sortedByDescending { it.createdAt }, policy, state,
                        persistenceFailed, model::refresh, settings,
                        play = { id, restart -> navigation.navigate("download_player/$id/$restart") },
                        pause = { model.action { container.downloads.pause(it) } },
                        retry = { id -> model.action { container.downloads.resume(id, session?.connection, if (session != null) container.repository else null) } },
                        remove = { ids -> model.action { ids.forEach { container.downloads.remove(it) } } })
                }
            }
            composable("download_settings") {
                ScreenFrame(stringResource(R.string.downloads), back = { if (!navigation.popBackStack()) back() }) { DownloadSettings(model) }
            }
            composable("download_player/{id}/{restart}") { entry ->
                val id = checkNotNull(entry.arguments?.getString("id"))
                val restart = entry.arguments?.getString("restart") == "true"
                var loaded by remember(id) { mutableStateOf<Pair<DownloadEntry, PlaybackProgress?>?>(null) }
                var failed by remember(id) { mutableStateOf(false) }
                LaunchedEffect(id) {
                    try { loaded = container.downloads.playback(id) }
                    catch (error: CancellationException) { throw error }
                    catch (_: Exception) { failed = true }
                }
                val data = loaded
                if (data == null) ScreenFrame(stringResource(R.string.downloads), back = { navigation.popBackStack() }) {
                    if (failed) Text(stringResource(R.string.download_action_error), Modifier.padding(24.dp)) else Loading()
                } else {
                    val download = data.first
                    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                    val activity = LocalActivity.current
                    val playback: PlaybackViewModel = viewModel(factory = viewModelFactory { initializer {
                        PlaybackViewModel(ExoPlaybackEngine(container, PlaybackSource("offline", download.title, false),
                            localUri = container.downloads.files.trustedUri(download.location),
                            volumeLevelingEnabled = container.playbackPreferences.volumeLevelingEnabled.value) {
                            val observed = System.nanoTime()
                            container.persistenceScope.launch { container.downloads.recordWatch(download, observed) }
                        }, landscape, if (!restart && data.second?.canResume == true) data.second!!.positionMs else 0,
                            onProgress = { progress ->
                                val observed = System.nanoTime()
                                container.persistenceScope.launch { container.downloads.saveProgress(download, progress, observed) }
                            })
                    } })
                    val fullscreen by playback.fullscreen.collectAsStateWithLifecycle()
                    val inPip = inPictureInPicture()
                    LaunchedEffect(landscape, inPip) { if (!inPip) playback.onOrientationChanged(landscape) }
                    fun fullscreen(enabled: Boolean) {
                        playback.setFullscreen(enabled)
                        activity?.requestedOrientation = if (enabled) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                    DisposableEffect(activity) { onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
                    BackHandler(fullscreen) { fullscreen(false) }
                    ScreenFrame(download.title, back = { navigation.popBackStack() }, fullscreen = fullscreen) {
                        Column {
                            if (persistenceFailed && !inPip) Text(stringResource(R.string.watch_progress_error), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                            PlaybackScreen(playback, fullscreen, ::fullscreen, title = download.title,
                                leavePlayer = { navigation.popBackStack() })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsList(entries: List<DownloadEntry>, policy: ParentalPolicy, state: DownloadUiState,
    persistenceFailed: Boolean, refresh: () -> Unit, settings: () -> Unit, play: (String, Boolean) -> Unit,
    pause: (String) -> Unit, retry: (String) -> Unit, remove: (List<String>) -> Unit) {
    val context = LocalContext.current
    val busy = state.busy
    val ids = entries.mapTo(mutableSetOf()) { it.id }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var deleting by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(ids) {
        selected = selected.intersect(ids)
        if (deleting?.any { it !in ids } == true) deleting = null
    }
    LibraryGrid(singleColumn = entries.size <= 1) {
        if (busy) item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.failed) item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(stringResource(R.string.download_action_error), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = refresh) { Text(stringResource(R.string.retry)) }
            }
        }
        if (persistenceFailed) item(span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(R.string.watch_progress_error), color = MaterialTheme.colorScheme.error)
        }
        if (entries.isEmpty() && !busy && !state.failed) item(span = { GridItemSpan(maxLineSpan) }) {
            LibraryEmptyState(R.drawable.ic_download, stringResource(R.string.download_empty), stringResource(R.string.download_offline_help)) {
                OutlinedButton(onClick = settings) {
                    Icon(painterResource(R.drawable.ic_folder), contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.download_folder), Modifier.padding(start = 8.dp))
                }
            }
        }
        if (entries.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                val used = entries.sumOf { if (it.status == DownloadStatus.MISSING) 0L else it.bytes }
                Text(stringResource(R.string.download_used, Formatter.formatShortFileSize(context, used)),
                    style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.download_offline_help), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { selected = if (selected == ids) emptySet() else ids }, enabled = !busy) {
                        Text(stringResource(R.string.download_select_all))
                    }
                    if (selected.isNotEmpty()) TextButton(onClick = { deleting = selected.toList() }, enabled = !busy,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                        Text(stringResource(R.string.download_remove_selected, selected.size))
                    }
                }
            }
        }
        items(entries, key = { it.id }) { entry ->
            DownloadCard(entry, entry.allowed(policy), entry.id in selected, busy,
                select = { selected = if (it) selected + entry.id else selected - entry.id },
                play = { restart -> play(entry.id, restart) }, pause = { pause(entry.id) }, retry = { retry(entry.id) },
                remove = { deleting = listOf(entry.id) })
        }
    }
    deleting?.let { pending -> AlertDialog(onDismissRequest = { deleting = null },
        title = { Text(stringResource(R.string.download_remove)) },
        text = { Text(stringResource(R.string.download_remove_confirm, pending.size) + "\n\n" + stringResource(R.string.download_remove_help)) },
        confirmButton = { TextButton(onClick = { deleting = null; remove(pending) }, enabled = !busy && ids.containsAll(pending),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(stringResource(R.string.download_remove))
        } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } }) }
}

@Composable
private fun DownloadCard(entry: DownloadEntry, allowed: Boolean, selected: Boolean, busy: Boolean, select: (Boolean) -> Unit,
    play: (Boolean) -> Unit, pause: () -> Unit, retry: () -> Unit, remove: () -> Unit) {
    val context = LocalContext.current
    // A blocked item can be selected and removed without exposing any title, even in accessibility labels.
    val title = if (allowed) entry.title.ifBlank { stringResource(R.string.untitled) } else stringResource(R.string.download_blocked)
    val statusColor = when {
        !allowed || entry.status == DownloadStatus.MISSING || entry.status == DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        entry.status == DownloadStatus.READY -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.secondary
    }
    Card(Modifier.fillMaxWidth(), border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(selected, enabled = !busy,
                role = Role.Checkbox, onValueChange = select), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!allowed) Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = statusColor)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Checkbox(selected, onCheckedChange = null, enabled = !busy)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(entry.status.label()), style = MaterialTheme.typography.labelLarge, color = statusColor)
                val bytes = Formatter.formatShortFileSize(context, entry.bytes)
                Text(entry.total?.let { stringResource(R.string.download_size, bytes, Formatter.formatShortFileSize(context, it)) } ?: bytes,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val total = entry.total
            if (total != null && total > 0 && (entry.active || entry.status == DownloadStatus.PAUSED)) {
                LinearProgressIndicator(progress = { (entry.bytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            } else if (entry.active) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (entry.failure != DownloadFailure.NONE && (allowed || entry.failure != DownloadFailure.BLOCKED)) {
                Text(stringResource(entry.failure.label()), color = MaterialTheme.colorScheme.error)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (allowed && entry.status == DownloadStatus.READY) {
                    val playLabel = stringResource(R.string.action_for_title, stringResource(R.string.play), title)
                    Button(onClick = { play(false) }, enabled = !busy, modifier = Modifier.semantics { contentDescription = playLabel }) {
                        Icon(painterResource(R.drawable.ic_play), contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.play), Modifier.padding(start = 6.dp))
                    }
                    DownloadButton(stringResource(R.string.restart_action), title, !busy) { play(true) }
                }
                if (entry.active) DownloadButton(stringResource(R.string.download_pause), title, !busy, onClick = pause)
                if (allowed && (entry.status == DownloadStatus.PAUSED || entry.status == DownloadStatus.FAILED)) {
                    DownloadButton(stringResource(if (entry.status == DownloadStatus.PAUSED) R.string.resume_action else R.string.retry),
                        title, !busy, onClick = retry)
                }
                DownloadButton(stringResource(if (entry.active) R.string.download_cancel else R.string.download_remove),
                    title, !busy && entry.status != DownloadStatus.DELETING, destructive = true, onClick = remove)
            }
        }
    }
}

@Composable
private fun DownloadButton(label: String, title: String, enabled: Boolean, destructive: Boolean = false, onClick: () -> Unit) {
    val description = stringResource(R.string.action_for_title, label, title)
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = description },
        colors = ButtonDefaults.textButtonColors(contentColor = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)) {
        Text(label)
    }
}

@Composable
private fun DownloadSettings(model: DownloadsViewModel) {
    val folder by model.downloads.folder.collectAsStateWithLifecycle()
    val wifi by model.downloads.wifiOnly.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var available by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(folder) {
        available = if (folder == null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { context.getSystemService(android.os.storage.StorageManager::class.java).let {
                manager -> manager.getAllocatableBytes(manager.getUuidForPath(context.filesDir))
            } }.getOrNull()
        } else null
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.action { model.downloads.setFolder(uri) }
    }
    SettingsPage {
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.failed) Text(stringResource(R.string.download_action_error), color = MaterialTheme.colorScheme.error)
        Card(Modifier.fillMaxWidth()) {
            val location = folder?.let { runCatching { DocumentsContract.getTreeDocumentId(it.toUri()).substringAfter(':') }.getOrNull() }
                ?: stringResource(R.string.download_internal)
            PreferenceRow(R.drawable.ic_folder, stringResource(R.string.download_folder), description = location)
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (folder == null) available?.let {
                    Text(stringResource(R.string.download_free, Formatter.formatShortFileSize(context, it)),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
                Text(stringResource(R.string.download_folder_help), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { picker.launch(null) }, enabled = !state.busy) {
                        Text(stringResource(R.string.download_choose_folder))
                    }
                    if (folder != null) TextButton(onClick = { model.action { model.downloads.setFolder(null) } }, enabled = !state.busy) {
                        Text(stringResource(R.string.download_internal))
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            PreferenceRow(R.drawable.ic_download, stringResource(R.string.download_wifi),
                Modifier.toggleable(wifi, enabled = !state.busy, role = Role.Switch,
                    onValueChange = { model.action { model.downloads.setWifiOnly(it) } })) {
                Switch(wifi, onCheckedChange = null, enabled = !state.busy)
            }
        }
    }
}

private fun DownloadStatus.label(): Int = when (this) {
    DownloadStatus.QUEUED -> R.string.download_queued
    DownloadStatus.DOWNLOADING -> R.string.download_downloading
    DownloadStatus.PAUSED -> R.string.download_paused
    DownloadStatus.READY -> R.string.download_ready
    DownloadStatus.FAILED -> R.string.download_failed
    DownloadStatus.MISSING -> R.string.download_missing
    DownloadStatus.DELETING -> R.string.download_deleting
}

private fun DownloadFailure.label(): Int = when (this) {
    DownloadFailure.NONE, DownloadFailure.NETWORK -> R.string.download_network_error
    DownloadFailure.STORAGE -> R.string.download_storage_error
    DownloadFailure.UNSUPPORTED -> R.string.download_unsupported
    DownloadFailure.SIGN_IN -> R.string.download_sign_in
    DownloadFailure.BLOCKED -> R.string.download_blocked
}
