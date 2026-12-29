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
import io.github.antocanza.iptvreceiver.model.FailureReason
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import io.github.antocanza.iptvreceiver.model.ProviderException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

private const val MIN_BUFFER_MS = 60_000
private const val MAX_BUFFER_MS = 90_000
private const val LIVE_MAX_BUFFER_MS = 120_000

@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackLoadControl(isLive: Boolean): DefaultLoadControl =
    DefaultLoadControl.Builder()
        .setBufferDurationsMsForStreaming(
            MIN_BUFFER_MS, if (isLive) LIVE_MAX_BUFFER_MS else MAX_BUFFER_MS,
            if (isLive) 1_500 else DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
            if (isLive) 4_000 else DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        )
        .setBufferDurationsMsForLocalPlayback(
            MIN_BUFFER_MS, MAX_BUFFER_MS,
            DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_FOR_LOCAL_PLAYBACK_MS,
            DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_FOR_LOCAL_PLAYBACK_MS,
        )
        // Keep Media3's track-based budget for on-demand media, including high-bitrate video.
        .apply { if (isLive) setTargetBufferBytes(56 * 1024 * 1024) }
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()

/** Keep the chosen quality across reconnects, but never cache a grant to open a stream. */
internal class PlaybackVariants(
    private val source: PlaybackSource,
    alternatives: List<PlaybackSource>,
    private val resolveLive: ((Boolean) -> List<PlaybackSource>)?,
    private val resolveAlternatives: (() -> List<PlaybackSource>)?,
) {
    private val fixed = listOf(source) + alternatives
    private var index = 0
    private var ts = false
    private var selected = source

    private fun choices(): List<PlaybackSource> {
        val resolved = if (source.isLive) resolveLive?.invoke(ts) else resolveAlternatives?.invoke()
        return (resolved ?: fixed).filter { it.isLive == source.isLive }.distinctBy { it.url }
            .ifEmpty { throw ProviderException(FailureReason.INVALID_STREAM) }
    }

    fun live(useTs: Boolean): PlaybackSource {
        ts = useTs
        val allowed = choices()
        // A catalog refresh can remove a variant between attempts.
        return allowed.getOrElse(index) { allowed.first() }.also { selected = it }
    }

    fun checkFiniteSource() {
        // A manual Retry must not reopen an old URL after a policy change rejected a fallback.
        if (resolveAlternatives != null && choices().none { it.url == selected.url }) {
            throw ProviderException(FailureReason.PARENTAL_BLOCKED)
        }
    }

    fun next(): PlaybackSource? {
        val allowed = choices()
        while (index < allowed.lastIndex) {
            val candidate = allowed[++index]
            if (candidate.url != selected.url) return candidate.also { selected = it }
        }
        return null
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
class ExoPlaybackEngine(
    context: Context,
    source: PlaybackSource,
    localUri: Uri? = null,
    volumeLevelingEnabled: Boolean = true,
    resolveLive: ((Boolean) -> List<PlaybackSource>)? = null,
    canSwitchToTs: Boolean = false,
    alternatives: List<PlaybackSource> = emptyList(),
    resolveAlternatives: (() -> List<PlaybackSource>)? = null,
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
        val variants = PlaybackVariants(source, alternatives, resolveLive, resolveAlternatives)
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
        val renderers = if (volumeLevelingEnabled) LevelingRenderersFactory(context.applicationContext)
            else DefaultRenderersFactory(context.applicationContext)
        player = ExoPlayer.Builder(context.applicationContext)
            .setRenderersFactory(renderers.setEnableDecoderFallback(true))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setMediaSourceFactory(mediaSources)
            .setLoadControl(playbackLoadControl(source.isLive))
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
        fun setSource(selected: PlaybackSource, positionMs: Long = 0) {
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
                if (positionMs > 0) player.setMediaItem(mediaItem, positionMs)
                else player.setMediaItem(mediaItem, true)
            }
        }
        // Finite sources must be attached before applying the saved position. Live
        // sources are attached once by prepareAndPlay and again only on recovery.
        if (!isLive) setSource(source)
        fun nextVariant(): Boolean {
            val next = variants.next() ?: return false
            val position = if (isLive) 0L else player.currentPosition.coerceAtLeast(0)
            setSource(next, position)
            player.prepare()
            return true
        }
        val allowFallback = localUri == null && (resolveLive != null || resolveAlternatives != null || alternatives.isNotEmpty())
        recovery = LivePlaybackRecovery(player, isLive, scope, canSwitchToTs && resolveLive != null,
            nextVariant = if (allowFallback) ::nextVariant else null,
            checkFiniteSource = if (localUri == null && resolveAlternatives != null) variants::checkFiniteSource else null,
        ) { useTs ->
            setSource(variants.live(useTs))
            player.prepare()
        }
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
