package io.github.antocanza.iptvreceiver.ui

import android.content.Context
import android.util.AttributeSet
import androidx.annotation.DrawableRes
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.DefaultTrackNameProvider
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import io.github.antocanza.iptvreceiver.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.NumberFormat
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
class DisplayPlayerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : PlayerView(context, attrs) {
    private var display: VideoDisplay? = null
    fun setVideoDisplay(value: VideoDisplay) {
        if (display == value) return
        display = value
        resizeMode = when (value.scale) {
            VideoScale.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            VideoScale.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            VideoScale.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
        val size = player?.videoSize
        val ratio = if (size != null && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
        onContentAspectRatioChanged(findViewById(androidx.media3.ui.R.id.exo_content_frame), ratio)
    }
    override fun onContentAspectRatioChanged(contentFrame: AspectRatioFrameLayout?, aspectRatio: Float) {
        // The override also applies when a live programme or adaptive stream changes size.
        super.onContentAspectRatioChanged(contentFrame, display?.aspect?.ratio ?: aspectRatio)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackTools(model: PlaybackViewModel, onGuide: (() -> Unit)?, visible: Boolean = true,
    onPictureInPicture: (() -> Unit)? = null, title: String = "", back: (() -> Unit)? = null,
    firstTool: FocusRequester? = null, onChannels: (() -> Unit)? = null) {
    val player = model.player
    val display by model.display.collectAsStateWithLifecycle()
    var tracks by remember(player) { mutableStateOf(player.currentTracks) }
    var speed by remember(player) { mutableFloatStateOf(player.playbackParameters.speed) }
    var dialog by remember(player) { mutableStateOf<String?>(null) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(value: Tracks) {
                tracks = value
                if (dialog == "subtitles" && value.groups.none { it.type == C.TRACK_TYPE_TEXT }) dialog = null
                if (dialog == "audio" && value.groups.none { it.type == C.TRACK_TYPE_AUDIO }) dialog = null
            }
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                speed = playbackParameters.speed
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    if (visible) {
        val locale = LocalConfiguration.current.locales[0]
        val rate = remember(locale, speed) {
            NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(speed) + "×"
        }
        val subtitles = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.length > 0 }
        val multiAudio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.sumOf { it.length } > 1
        val captionsOn = tracks.isTypeSelected(C.TRACK_TYPE_TEXT)
        PlaybackToolbar(listOfNotNull(
            if (onChannels != null) PlaybackAction(R.drawable.ic_live_tv, stringResource(R.string.player_live_list), onClick = onChannels) else null,
            PlaybackAction(R.drawable.ic_clock, stringResource(R.string.player_speed), caption = rate,
                stateLabel = rate) { dialog = "speed" },
            if (subtitles) PlaybackAction(R.drawable.ic_subtitles, stringResource(R.string.player_subtitles),
                selected = captionsOn, stateLabel = stringResource(if (captionsOn) R.string.player_yes else R.string.player_no)) {
                dialog = "subtitles"
            } else null,
            if (multiAudio) PlaybackAction(R.drawable.ic_audio, stringResource(R.string.player_audio)) { dialog = "audio" } else null,
            PlaybackAction(R.drawable.ic_display, stringResource(R.string.player_display)) { dialog = "display" },
            if (onGuide != null) PlaybackAction(R.drawable.ic_calendar, stringResource(R.string.tv_guide), onClick = onGuide) else null,
            PlaybackAction(R.drawable.ic_info, stringResource(R.string.player_info)) { dialog = "info" },
            if (onPictureInPicture != null) PlaybackAction(R.drawable.ic_picture_in_picture, stringResource(R.string.player_pip),
                onClick = onPictureInPicture) else null,
        ), title, back, firstTool)
    }
    when (dialog) {
        "display" -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text(stringResource(R.string.player_display)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SectionLabel(R.string.player_scale)
                    Column(Modifier.selectableGroup()) {
                        VideoScale.entries.forEach { scale ->
                            Choice(stringResource(when (scale) {
                                VideoScale.FIT -> R.string.player_fit
                                VideoScale.ZOOM -> R.string.player_zoom
                                VideoScale.STRETCH -> R.string.player_stretch
                            }), display.scale == scale, initial = display.scale == scale) {
                                model.setDisplay(display.copy(scale = scale))
                            }
                        }
                    }
                    SectionLabel(R.string.player_aspect)
                    Column(Modifier.selectableGroup()) {
                        Choice(stringResource(R.string.player_auto), display.aspect == VideoAspect.AUTO) {
                            model.setDisplay(display.copy(aspect = VideoAspect.AUTO))
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for ((aspect, label) in listOf(VideoAspect.WIDE to "16:9", VideoAspect.CLASSIC to "4:3", VideoAspect.CINEMA to "21:9")) {
                                val selected = display.aspect == aspect
                                Box(Modifier.weight(1f).heightIn(min = 48.dp).tvFocus().clip(MaterialTheme.shapes.medium)
                                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .selectable(selected, role = Role.RadioButton) { model.setDisplay(display.copy(aspect = aspect)) },
                                    contentAlignment = Alignment.Center) {
                                    Text(label, style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { dialog = null }, modifier = Modifier.tvFocus()) {
                Text(stringResource(R.string.dismiss))
            } })
        "subtitles", "audio" -> {
            val context = LocalContext.current
            val resources = LocalResources.current
            val type = if (dialog == "subtitles") C.TRACK_TYPE_TEXT else C.TRACK_TYPE_AUDIO
            val memory = model.trackMemory
            val title = stringResource(if (type == C.TRACK_TYPE_TEXT) R.string.player_subtitles else R.string.player_audio) +
                if (memory == null) "" else "\n" + stringResource(if (memory.forSeries) R.string.player_track_scope_series
                    else R.string.player_track_scope_account)
            DisposableEffect(player, context, resources, title, type, tracks) {
                val names = DefaultTrackNameProvider(resources)
                val labels = java.util.IdentityHashMap<Format, String>()
                val groups = tracks.groups.filter { it.type == type }
                val formats = groups.flatMap { group -> (0 until group.length).map(group::getTrackFormat) }
                formats.forEachIndexed { index, format -> labels[format] = resources.getString(R.string.player_track_number, index + 1, names.getTrackName(format)) }
                val builder = if (memory == null) TrackSelectionDialogBuilder(context, title, player, type)
                else TrackSelectionDialogBuilder(context, title, groups) { disabled, overrides ->
                    memory.select(type, disabled, overrides.values.firstOrNull())
                }.apply {
                    val selectedTrack = player.trackSelectionParameters.overrides.values.firstOrNull { it.type == type }
                        ?: memory.restoredSelection(type, groups)
                    if (selectedTrack != null) setOverride(selectedTrack)
                }
                val selector = builder
                    .setTrackNameProvider { format -> labels[format] ?: names.getTrackName(format) }
                    .setShowDisableOption(type == C.TRACK_TYPE_TEXT)
                    .setIsDisabled(type in player.trackSelectionParameters.disabledTrackTypes)
                    .build()
                selector.setOnDismissListener { dialog = null }
                selector.show()
                onDispose { selector.setOnDismissListener(null); selector.dismiss() }
            }
        }
        "speed" -> AlertDialog(onDismissRequest = { dialog = null }, title = { Text(stringResource(R.string.player_speed)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for (option in listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)) Choice("$option ×", speed == option, initial = speed == option) {
                    player.setPlaybackSpeed(option); dialog = null
                }
            } }, confirmButton = { TextButton(onClick = { dialog = null }, modifier = Modifier.tvFocus()) {
                Text(stringResource(R.string.dismiss))
            } })
        "info" -> StreamInfo(model) { dialog = null }
    }
}

private class PlaybackAction(@DrawableRes val icon: Int, val label: String, val caption: String = label,
    val selected: Boolean? = null, val stateLabel: String? = null, val onClick: () -> Unit)

@Composable
private fun PlaybackToolbar(actions: List<PlaybackAction>, title: String, back: (() -> Unit)?, firstTool: FocusRequester?) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.labelLarge
    BoxWithConstraints(Modifier.zIndex(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout).padding(8.dp),
        contentAlignment = Alignment.TopEnd) {
        val showTitle = back != null && title.isNotBlank() && maxWidth >= 640.dp
        val reserved = if (back == null) 0.dp else if (showTitle) 240.dp else 64.dp
        val innerWidth = constraints.maxWidth - with(density) { (reserved + 8.dp).roundToPx() }
        val labels = playbackCaptionVisibility(innerWidth, with(density) { 48.dp.roundToPx() },
            actions.map { measurer.measure(it.caption, style, maxLines = 1).size.width + 2 })
        val background = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) {
                Surface(shape = MaterialTheme.shapes.large, color = background, contentColor = MaterialTheme.colorScheme.onSurface) {
                    ActionIcon(R.drawable.ic_arrow_back, stringResource(R.string.back), Modifier.padding(4.dp), onClick = back)
                }
                Spacer(Modifier.width(8.dp))
            }
            if (showTitle) Text(title, Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.titleMedium, color = Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            else Spacer(Modifier.weight(1f))
            Surface(shape = MaterialTheme.shapes.large, color = background, contentColor = MaterialTheme.colorScheme.onSurface) {
                FlowRow(Modifier.padding(4.dp), horizontalArrangement = Arrangement.End) {
                    actions.forEachIndexed { index, action ->
                        val target = if (index == 0 && firstTool != null) Modifier.focusRequester(firstTool) else Modifier
                        ActionIcon(action.icon, action.label, target, selected = action.selected, stateLabel = action.stateLabel,
                            onVideo = true, caption = action.caption.takeIf { labels[index] }, onClick = action.onClick)
                    }
                }
            }
        }
    }
}

// Reserve every touch target first, then fit complete localized captions in priority order.
internal fun playbackCaptionVisibility(width: Int, touchTarget: Int, captionWidths: List<Int>): List<Boolean> {
    var space = width - touchTarget * captionWidths.size
    return captionWidths.map { caption ->
        val fits = caption <= space
        if (fits) space -= caption
        fits
    }
}

@Composable
private fun SectionLabel(label: Int) {
    Text(stringResource(label), Modifier.padding(vertical = 6.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Choice(title: String, selected: Boolean, initial: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).tvInitialFocus(initial).tvFocus().clip(MaterialTheme.shapes.medium)
        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
        .selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null)
        Text(title, Modifier.padding(start = 12.dp), color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun StreamInfo(model: PlaybackViewModel, close: () -> Unit) {
    val player = model.player
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(player) { while (isActive) { delay(1000); tick++ } }
    // Read on the player's main thread, including renderer format changes within one adaptive group.
    val snapshot = remember(player, tick) {
        val exo = player as? ExoPlayer
        Triple(exo?.videoFormat, exo?.audioFormat, player.currentTracks)
    }
    val live = model.liveStats
    val buffer = if (live != null) player.totalBufferedDuration else 0L
    val offset = if (live != null) player.currentLiveOffset else -1L
    val canGoLive = model.canGoLive()
    val unknown = stringResource(R.string.player_unknown)
    val locale = LocalConfiguration.current.locales[0]
    val resources = LocalResources.current
    val names = remember(resources) { DefaultTrackNameProvider(resources) }
    fun number(value: Int?) = value?.takeIf { it > 0 }?.toString() ?: unknown
    fun rate(value: Int?) = value?.takeIf { it > 0 }?.let { "${it / 1000} kb/s" } ?: unknown
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.player_info)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            live?.let { stats ->
                SectionLabel(R.string.live_tv)
                Info(R.string.live_format, stats.format)
                Info(R.string.live_buffer, formatWatchTime(buffer))
                if (offset >= 0) Info(R.string.live_delay, formatWatchTime(offset))
                Info(R.string.live_gaps, stats.interruptions.toString())
                Info(R.string.live_reconnects, stats.reconnects.toString())
                Info(R.string.live_dropped, stats.droppedFrames.toString())
                HorizontalDivider()
            }
            SectionLabel(R.string.player_video)
            val video = snapshot.first
            Info(R.string.player_codec, video?.codecs ?: video?.sampleMimeType ?: unknown)
            Info(R.string.player_resolution, if (video != null && video.width > 0 && video.height > 0) "${video.width} × ${video.height}" else unknown)
            val size = player.videoSize
            Info(R.string.player_aspect, if (size.height > 0) String.format(locale, "%.3f:1", size.width * size.pixelWidthHeightRatio / size.height) else unknown)
            Info(R.string.player_fps, video?.frameRate?.takeIf { it > 0 }?.let { String.format(locale, "%.3f fps", it) } ?: unknown)
            Info(R.string.player_bitrate, rate(video?.averageBitrate))
            val color = video?.colorInfo
            val colorName = when (color?.colorSpace) { C.COLOR_SPACE_BT709 -> "BT.709"; C.COLOR_SPACE_BT2020 -> "BT.2020"; C.COLOR_SPACE_BT601 -> "BT.601"; else -> unknown }
            val transfer = when (color?.colorTransfer) { C.COLOR_TRANSFER_ST2084 -> "HDR10 / PQ"; C.COLOR_TRANSFER_HLG -> "HLG"; C.COLOR_TRANSFER_SDR -> "SDR"; else -> unknown }
            Info(R.string.player_color, "$colorName · $transfer · ${color?.lumaBitdepth?.takeIf { it > 0 }?.let { "$it-bit" } ?: unknown}")
            val audio = snapshot.second
            HorizontalDivider()
            SectionLabel(R.string.player_audio)
            Info(R.string.player_codec, audio?.codecs ?: audio?.sampleMimeType ?: unknown)
            Info(R.string.player_channels, number(audio?.channelCount))
            Info(R.string.player_sample_rate, audio?.sampleRate?.takeIf { it > 0 }?.let { "$it Hz" } ?: unknown)
            Info(R.string.language, audio?.language?.takeUnless { it == "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(locale) } ?: unknown)
            Info(R.string.player_bitrate, rate(audio?.averageBitrate))
            snapshot.third.groups.filter { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_TEXT }.forEach { group ->
                for (i in 0 until group.length) {
                    Text((if (group.isTrackSelected(i)) "✓ " else "") + names.getTrackName(group.getTrackFormat(i)),
                        Modifier.infoLine())
                }
            }
            HorizontalDivider()
            Info(R.string.player_duration, player.duration.takeIf { it > 0 }?.let { "${it / 60000}:${(it / 1000 % 60).toString().padStart(2, '0')}" } ?: unknown)
            Info(R.string.player_seekable, stringResource(if (player.isCurrentMediaItemSeekable) R.string.player_yes else R.string.player_no))
            Text(stringResource(if (model.isLive) R.string.live_tv else R.string.player_on_demand))
        }
    }, dismissButton = {
        if (canGoLive) TextButton(onClick = { model.goLive(); close() }, modifier = Modifier.tvFocus()) {
            Text(stringResource(R.string.live_jump))
        }
    }, confirmButton = { TextButton(onClick = close, modifier = Modifier.tvFocus()) {
        Text(stringResource(R.string.dismiss))
    } })
}

// Stream info can be taller than a TV viewport and has no scroll gestures on a remote.
@Composable
private fun Modifier.infoLine(): Modifier = if (LocalTv.current) tvFocus().focusable().padding(6.dp) else this

@Composable
private fun Info(label: Int, value: String) {
    Row(Modifier.fillMaxWidth().infoLine(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
    }
}
