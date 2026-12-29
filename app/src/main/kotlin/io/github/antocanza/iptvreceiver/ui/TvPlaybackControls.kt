package io.github.antocanza.iptvreceiver.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import io.github.antocanza.iptvreceiver.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal enum class TvTransport { TOGGLE, PLAY, PAUSE, BACKWARD, FORWARD, TOOLS, TRANSPORT, INFO, GUIDE }

/** Media buttons work throughout the overlay. OK and horizontal arrows belong to the focused control. */
internal fun tvTransport(keyCode: Int, inTools: Boolean): TvTransport? = when (keyCode) {
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> TvTransport.TOGGLE
    KeyEvent.KEYCODE_MEDIA_PLAY -> TvTransport.PLAY
    KeyEvent.KEYCODE_MEDIA_PAUSE -> TvTransport.PAUSE
    KeyEvent.KEYCODE_MEDIA_REWIND -> TvTransport.BACKWARD
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> TvTransport.FORWARD
    KeyEvent.KEYCODE_INFO -> TvTransport.INFO
    KeyEvent.KEYCODE_GUIDE -> TvTransport.GUIDE
    KeyEvent.KEYCODE_DPAD_DOWN -> TvTransport.TRANSPORT
    else -> if (inTools) null else when (keyCode) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> TvTransport.TOGGLE
        KeyEvent.KEYCODE_DPAD_LEFT -> TvTransport.BACKWARD
        KeyEvent.KEYCODE_DPAD_RIGHT -> TvTransport.FORWARD
        KeyEvent.KEYCODE_DPAD_UP -> TvTransport.TOOLS
        else -> null
    }
}

private fun PlaybackViewModel.playOnTv() {
    if (player.playerError != null || player.playbackState == Player.STATE_IDLE ||
        (isLive && player.playbackState == Player.STATE_ENDED)) {
        retry()
    } else {
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }
}

/**
 * Keep the transport attached while the overlay is hidden. Media3's touch controller
 * would otherwise consume the first OK just to make its buttons visible.
 */
@Composable
internal fun TvPlaybackControls(model: PlaybackViewModel, guide: (() -> Unit)?, title: String, leave: (() -> Unit)?,
    channelAction: ((ChannelAction) -> Unit)? = null) {
    val player = model.player
    val center = remember { FocusRequester() }
    val tools = remember { FocusRequester() }
    var inTools by remember { mutableStateOf(false) }
    var visible by remember(player) { mutableStateOf(true) }
    var interaction by remember(player) { mutableIntStateOf(0) }
    var showInfo by remember(player) { mutableStateOf(false) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var canSeek by remember(player) { mutableStateOf(model.canSkip) }
    var showPause by remember(player) { mutableStateOf(player.playWhenReady && player.playbackState != Player.STATE_ENDED) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playing = player.isPlaying
                canSeek = model.canSkip
                showPause = player.playWhenReady && player.playbackState != Player.STATE_ENDED
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(playing, interaction, inTools) {
        visible = true
        if (playing && !inTools) {
            delay(4_000)
            visible = false
        }
    }

    fun handle(command: TvTransport) {
        interaction++
        when (command) {
            TvTransport.INFO -> showInfo = true
            TvTransport.GUIDE -> guide?.invoke()
            TvTransport.TOOLS -> tools.requestFocus()
            TvTransport.TRANSPORT -> center.requestFocus()
            TvTransport.PAUSE -> model.pause()
            TvTransport.PLAY -> model.playOnTv()
            TvTransport.TOGGLE -> if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
                model.pause()
            } else model.playOnTv()
            TvTransport.BACKWARD, TvTransport.FORWARD -> model.skip(command == TvTransport.FORWARD)
        }
    }

    if (showInfo) StreamInfo(model) { showInfo = false }
    Box(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (!inTools && channelAction != null) {
            val action = when (key.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> ChannelAction.Down
                KeyEvent.KEYCODE_DPAD_RIGHT -> ChannelAction.Up
                KeyEvent.KEYCODE_DPAD_DOWN -> ChannelAction.List
                else -> null
            }
            if (action != null) {
                if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) channelAction(action)
                return@onPreviewKeyEvent true
            }
        }
        val command = tvTransport(key.keyCode, inTools) ?: return@onPreviewKeyEvent false
        if (command == TvTransport.GUIDE && guide == null) return@onPreviewKeyEvent false
        // A held arrow can scrub repeatedly. A held OK must never alternate play/pause.
        if (key.action == KeyEvent.ACTION_DOWN &&
            (key.repeatCount == 0 || command == TvTransport.BACKWARD || command == TvTransport.FORWARD)) {
            handle(command)
        }
        true
    }.graphicsLayer { alpha = if (visible) 1f else 0f }
        .semantics { if (!visible) hideFromAccessibility() }
        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent, Color.Black.copy(alpha = 0.95f))))
        .padding(16.dp)) {
        Box(Modifier.onFocusChanged { inTools = it.hasFocus }.focusGroup()) {
            PlaybackTools(model, guide, title = title, back = leave, firstTool = tools,
                onChannels = channelAction?.let { action -> { action(ChannelAction.List) } })
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (canSeek) Text("← " + stringResource(R.string.player_pip_back), Modifier.weight(1f),
                    color = Color.White, textAlign = TextAlign.End)
                else Spacer(Modifier.weight(1f))
                Button(onClick = { handle(TvTransport.TOGGLE) },
                    modifier = Modifier.focusRequester(center).tvInitialFocus().tvFocus().heightIn(min = 52.dp)) {
                    if (showPause) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(2) { Box(Modifier.size(5.dp, 18.dp).background(MaterialTheme.colorScheme.onPrimary)) }
                        }
                    } else Icon(painterResource(R.drawable.ic_play), null)
                    Text(stringResource(if (showPause) R.string.player_pause else R.string.play),
                        Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
                }
                if (canSeek) Text(stringResource(R.string.player_pip_forward) + " →", Modifier.weight(1f), color = Color.White)
                else Spacer(Modifier.weight(1f))
            }
            if (channelAction != null) Text(stringResource(R.string.player_live_remote_hint), color = MaterialTheme.colorScheme.primary)
            else if (model.isLive) Text(stringResource(R.string.live_tv), color = MaterialTheme.colorScheme.primary)
            else if (visible) TvPlaybackProgress(model)
        }
    }
}

@Composable
private fun TvPlaybackProgress(model: PlaybackViewModel) {
    val player = model.player
    val pending by model.seekPreview.collectAsState()
    var position by remember(player) { mutableLongStateOf(player.currentPosition) }
    var duration by remember(player) { mutableLongStateOf(player.duration) }
    LaunchedEffect(player) {
        while (isActive) {
            position = player.currentPosition
            duration = player.duration
            delay(500)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val shown = pending ?: position.coerceAtLeast(0)
        Text(formatWatchTime(shown), color = Color.White)
        if (duration > 0) {
            LinearProgressIndicator(progress = { (shown.toFloat() / duration).coerceIn(0f, 1f) },
                modifier = Modifier.weight(1f), drawStopIndicator = {})
            Text(formatWatchTime(duration), color = Color.White)
        }
    }
}
