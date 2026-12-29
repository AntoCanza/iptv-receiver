package io.github.antocanza.iptvreceiver.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as PlayerR
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.MainActivity
import io.github.antocanza.iptvreceiver.data.InvalidStreamSchemeException
import io.github.antocanza.iptvreceiver.data.TrackPreferences
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.data.accountKey
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import io.github.antocanza.iptvreceiver.playback.PlaybackRecoveryState
import kotlinx.coroutines.delay

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlaybackScreen(model: PlaybackViewModel, fullscreen: Boolean, onFullscreenChange: (Boolean) -> Unit,
    onGuide: (() -> Unit)? = null, title: String = "", leavePlayer: (() -> Unit)? = null,
    target: WatchTarget? = null, repository: CatalogRepository? = null, connection: ProviderConnection? = null,
    channels: List<CatalogItem> = emptyList(), previous: CatalogItem? = null,
    onChannel: ((CatalogItem) -> Unit)? = null, onChannelsLoaded: (List<CatalogItem>) -> Unit = {},
    offlineAccount: String? = null, preview: Boolean = false) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalActivity.current
    val tv = LocalTv.current
    val pip = if (tv) null else (activity as? MainActivity)?.pictureInPicture
    val inPip = pip?.presenting == true
    if (tv && !preview && leavePlayer != null) BackHandler(onBack = leavePlayer)
    val player = model.player
    val context = LocalContext.current.applicationContext
    DisposableEffect(model, connection, offlineAccount, target?.item?.id) {
        val account = offlineAccount ?: connection?.let { runCatching { accountKey(it) }.getOrNull() }
        if (account != null && target != null) {
            val series = target.item.takeIf { it.type == ContentType.SERIES }?.id
            model.bindTracks(TrackPreferences(context.getSharedPreferences("playback", Context.MODE_PRIVATE), account, series))
        }
        onDispose { model.dismissChannels() }
    }
    val live = remember(model, target?.item?.id, connection, repository, preview) {
        if (!preview && model.isLive && target?.item?.type == ContentType.LIVE && repository != null && connection != null) {
            model.channels(repository, connection, target.item, channels, previous)
        } else null
    }
    val channelAction: ((ChannelAction) -> Unit)? = if (live != null && onChannel != null && !inPip) {
        { action -> live.command(action, onChannelsLoaded, onChannel) }
    } else null
    val panel = live?.panel?.collectAsStateWithLifecycle()?.value
    val openChannels: (() -> Unit)? = channelAction?.let { action -> { action(ChannelAction.List) } }
    val recoveryState by model.recoveryState.collectAsStateWithLifecycle()
    val keepScreenOn by model.keepScreenOn.collectAsStateWithLifecycle()
    val display by model.display.collectAsStateWithLifecycle()
    DisposableEffect(model, pip) {
        pip?.attach(model)
        onDispose { pip?.detach(model) }
    }
    SideEffect {
        pip?.update()
        if (inPip || preview) model.dismissChannels()
    }
    var controlsVisible by remember(player) { mutableStateOf(true) }
    var failed by remember(player) { mutableStateOf(player.playerError != null) }
    var buffering by remember(player) { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var invalidStreamScheme by remember(player) { mutableStateOf(isInvalidStream(player.playerError)) }
    var decodingFailure by remember(player) { mutableStateOf(isDecodingFailure(player.playerError)) }
    DisposableEffect(player, lifecycle, pip) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_READY) {
                    failed = false
                    invalidStreamScheme = false
                    decodingFailure = false
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                invalidStreamScheme = isInvalidStream(error)
                decodingFailure = isDecodingFailure(error)
                failed = true
                buffering = false
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && pip == null) model.onHostStopped(activity?.isChangingConfigurations == true)
        }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            // TV has no PiP controller to pause a session detached by navigation.
            if (tv) model.onHostStopped(activity?.isChangingConfigurations == true)
            else if (activity?.isChangingConfigurations == false) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    DisposableEffect(activity, keepScreenOn) {
        val window = activity?.window
        if (keepScreenOn) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(activity, fullscreen, inPip) {
        val window = activity?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (fullscreen && !inPip) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        } else bars?.show(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val colors = MaterialTheme.colorScheme
    val reconnecting = recoveryState == PlaybackRecoveryState.RECONNECTING
    val terminalFailure = !reconnecting && (failed || recoveryState == PlaybackRecoveryState.FAILED)
    Box(Modifier.fillMaxSize().background(colors.scrim).onPreviewKeyEvent { event ->
        if (channelAction == null) return@onPreviewKeyEvent false
        val key = event.nativeKeyEvent
        val action = channelKey(key.keyCode, hasGuide = onGuide != null && panel == null) ?: return@onPreviewKeyEvent false
        if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) channelAction(action)
        true
    }) {
        AndroidView(factory = { DisplayPlayerView(it).apply {
            useController = !tv && !inPip && !preview && panel == null
            this.player = player
            setEnableComposeSurfaceSyncWorkaround(true)
            setVideoDisplay(display)
            if (tv) {
                // Keep the native video/subtitle surface, but let the TV overlay own every remote event.
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                isFocusable = false
                isClickable = false
            } else {
                setShowSubtitleButton(false)
                setShowNextButton(false)
                setShowPreviousButton(false)
                if (!model.isLive) {
                    // Coalesce the touch buttons as well as PiP actions and remote keys.
                    findViewById<View>(PlayerR.id.exo_rew_with_amount)?.setOnClickListener { model.skip(false) }
                    findViewById<View>(PlayerR.id.exo_ffwd_with_amount)?.setOnClickListener { model.skip(true) }
                }
                styleController(colors)
                findViewById<View>(PlayerR.id.exo_settings)?.visibility = View.GONE
                setFullscreenButtonState(fullscreen)
                setFullscreenButtonClickListener(onFullscreenChange)
            }
        } }, modifier = Modifier.fillMaxSize(), update = {
            if (it.player !== player) it.player = player
            it.setVideoDisplay(display)
            if (tv) return@AndroidView
            pip?.setSourceView(it)
            val hadController = it.useController
            it.useController = !inPip && !preview && panel == null
            if (!it.useController) it.hideController()
            else if (!hadController) it.showController()
            val controllerView = it
            it.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controlsVisible = controllerView.isControllerFullyVisible })
            controlsVisible = it.isControllerFullyVisible
            it.findViewById<View>(PlayerR.id.exo_settings)?.visibility = View.GONE
            // Media3 reports programmatic state changes to its click listener too.
            // Suppress that callback so an automatic rotation never locks orientation.
            it.setFullscreenButtonClickListener(null)
            it.setFullscreenButtonState(fullscreen)
            it.setFullscreenButtonClickListener(onFullscreenChange)
        }, onRelease = {
            pip?.clearSourceView(it)
            it.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
            it.setFullscreenButtonClickListener(null)
            it.player = null
        })
        if (preview && !inPip && !tv) {
            ActionIcon(R.drawable.ic_display, stringResource(R.string.full_screen),
                Modifier.align(Alignment.BottomEnd).padding(6.dp).background(colors.scrim.copy(alpha = 0.75f),
                    MaterialTheme.shapes.medium)) { onFullscreenChange(true) }
        } else if (!preview && panel == null && !inPip) {
            if (tv && !terminalFailure) TvPlaybackControls(model, onGuide, title, leavePlayer, channelAction)
            else if (!tv) PlaybackTools(model, onGuide, controlsVisible, title = title, back = leavePlayer.takeIf { fullscreen },
                onPictureInPicture = pip?.takeIf { it.supported }?.let { { it.enter() } }, onChannels = openChannels)
        }
        if (panel != null && channelAction != null && onChannel != null) {
            ChannelOverlay(live, panel, channelAction, onChannel, onGuide)
        } else if (terminalFailure) {
            if (!inPip) PlaybackFailure(Modifier.align(Alignment.Center), message = when {
                invalidStreamScheme -> FailureReason.INVALID_STREAM.localized()
                decodingFailure -> stringResource(R.string.playback_decoding_failed)
                else -> stringResource(R.string.playback_failed)
            }) {
                failed = false
                buffering = true
                model.retry()
            }
        } else if (reconnecting || buffering) {
            if (inPip || preview) CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp), strokeWidth = 3.dp)
            else PlaybackLoading(Modifier.align(Alignment.Center).offset {
                IntOffset(0, if (!tv && controlsVisible) (-60).dp.roundToPx() else 0)
            }, reconnecting = reconnecting)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun PlayerView.styleController(colors: ColorScheme) {
    // Keep Media3's transport buttons, seek gestures and visibility animations.
    val accent = colors.primary.toArgb()
    findViewById<ImageView>(PlayerR.id.exo_play_pause)?.imageTintList = ColorStateList.valueOf(accent)
    findViewById<DefaultTimeBar>(PlayerR.id.exo_progress)?.apply {
        setPlayedColor(accent)
        setScrubberColor(accent)
        setBufferedColor(colors.secondary.copy(alpha = 0.65f).toArgb())
    }
    findViewById<View>(PlayerR.id.exo_controls_background)?.background = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(colors.surface.copy(alpha = 0.7f).toArgb(), colors.scrim.copy(alpha = 0.4f).toArgb(),
            colors.surface.copy(alpha = 0.8f).toArgb())
    )
}

@Composable
private fun PlaybackLoading(modifier: Modifier, reconnecting: Boolean) {
    var slow by remember(reconnecting) { mutableStateOf(false) }
    LaunchedEffect(reconnecting) {
        if (!reconnecting) {
            delay(10_000)
            slow = true
        }
    }
    Surface(modifier.padding(horizontal = 16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(when {
                reconnecting -> R.string.player_reconnecting
                slow -> R.string.player_slow
                else -> R.string.player_buffering
            }),
                style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun PlaybackFailure(modifier: Modifier, message: String, retry: () -> Unit) {
    Surface(modifier.padding(16.dp).widthIn(max = 420.dp), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_info), null, tint = MaterialTheme.colorScheme.error)
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Button(onClick = retry, modifier = Modifier.heightIn(min = 48.dp).tvInitialFocus().tvFocus()) {
                Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(20.dp))
                Text(stringResource(R.string.retry), Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
internal fun inPictureInPicture(): Boolean = !LocalTv.current &&
    (LocalActivity.current as? MainActivity)?.pictureInPicture?.presenting == true

private fun isInvalidStream(error: PlaybackException?): Boolean =
    generateSequence<Throwable>(error) { it.cause }.any { it is InvalidStreamSchemeException }

private fun isDecodingFailure(error: PlaybackException?): Boolean = error?.errorCode in setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
)
