package io.github.antocanza.iptvreceiver.playback

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.ContentDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import io.github.antocanza.iptvreceiver.data.StreamDataSourceFactory
import io.github.antocanza.iptvreceiver.data.LiveManifestSession
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

@androidx.annotation.OptIn(UnstableApi::class)
class ExoPlaybackEngine(
    context: Context,
    source: PlaybackSource,
    localUri: Uri? = null,
    volumeLevelingEnabled: Boolean = true,
    private val resolveLive: ((Boolean) -> PlaybackSource)? = null,
    canSwitchToTs: Boolean = false,
    onFirstPlayback: () -> Unit = {},
) : PlaybackEngine {
    override val isLive = source.isLive
    override val player: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recovery: LivePlaybackRecovery
    private val screenAwake: PlaybackScreenAwake
    override val recoveryState get() = recovery.state
    override val keepScreenOn get() = screenAwake.keepScreenOn
    private var droppedFrames = 0
    private var liveFormat = ""
    override val liveStats get() = if (isLive) LiveStats(liveFormat, recovery.interruptions,
        recovery.reconnects, droppedFrames) else null

    init {
        require(localUri == null || (!source.isLive && localUri.scheme in setOf("file", "content")))
        val http = DefaultHttpDataSource.Factory().setUserAgent("IPTVReceiver/0.1")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(if (source.isLive) 5_000 else 15_000)
            .setReadTimeoutMs(if (source.isLive) 15_000 else 45_000)
        // Local playback has no HTTP fallback. Provider manifest/segment requests keep their HTTP-only guard.
        val dataSources = when (localUri?.scheme) {
            "file" -> DataSource.Factory { FileDataSource() }
            "content" -> DataSource.Factory { ContentDataSource(context.applicationContext) }
            else -> StreamDataSourceFactory(http)
        }
        val mediaSources = DefaultMediaSourceFactory(dataSources)
        if (source.isLive) mediaSources.setLoadErrorHandlingPolicy(LiveLoadErrorPolicy())
        val loadControl = if (source.isLive) DefaultLoadControl.Builder()
            // Start promptly. The byte cap bounds the larger forward window at high bitrates.
            .setBufferDurationsMsForStreaming(60_000, 120_000, 1_500, 4_000)
            .setTargetBufferBytes(56 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholdsForStreaming(false)
            .build() else DefaultLoadControl()
        val renderers = if (volumeLevelingEnabled) LevelingRenderersFactory(context.applicationContext)
            else DefaultRenderersFactory(context.applicationContext)
        player = ExoPlayer.Builder(context.applicationContext)
            .setRenderersFactory(renderers.setEnableDecoderFallback(true))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setMediaSourceFactory(mediaSources)
            .setLoadControl(loadControl)
            .build().apply {
                addListener(FirstPlaybackListener(onFirstPlayback))
                if (source.isLive) addAnalyticsListener(object : AnalyticsListener {
                    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, dropped: Int, elapsedMs: Long) {
                        droppedFrames += dropped
                    }
                })
                setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                setHandleAudioBecomingNoisy(true)
            }
        fun setSource(selected: PlaybackSource) {
            val uri = localUri ?: selected.url.toUri()
            val mediaItem = MediaItem.Builder().setUri(uri).apply {
                if (isLive) setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(30_000).build())
                selected.durationMs?.let { setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(it).build()) }
            }.build()
            if (isLive && uri.path?.endsWith(".m3u8", ignoreCase = true) == true) {
                liveFormat = "HLS"
                val session = LiveManifestSession(selected.url)
                val hls = HlsMediaSource.Factory(HlsDataSourceFactory { dataType ->
                    StreamDataSourceFactory(http, session.takeIf { dataType == C.DATA_TYPE_MANIFEST }).createDataSource()
                }).setPlaylistParserFactory(SessionHlsPlaylistParserFactory(session))
                    .setLoadErrorHandlingPolicy(LiveLoadErrorPolicy())
                player.setMediaSource(hls.createMediaSource(mediaItem), true)
            } else {
                liveFormat = if (uri.path?.endsWith(".ts", ignoreCase = true) == true) "TS" else "—"
                player.setMediaItem(mediaItem, true)
            }
        }
        // Finite sources must be attached before applying the saved position. Live
        // sources are attached once by prepareAndPlay and again only on recovery.
        if (!isLive) setSource(source)
        recovery = LivePlaybackRecovery(player, isLive, scope, canSwitchToTs && resolveLive != null, reloadStream = { useTs ->
            setSource(resolveLive?.invoke(useTs) ?: source)
            player.prepare()
        })
        screenAwake = PlaybackScreenAwake(player, recovery.state, scope)
    }

    override fun prepareAndPlay() {
        recovery.prepareAndPlay()
        screenAwake.onPlaybackRequested()
    }
    override fun pause() = recovery.pause()
    override fun release() {
        screenAwake.release()
        recovery.release()
        scope.cancel()
        player.release()
    }
}
