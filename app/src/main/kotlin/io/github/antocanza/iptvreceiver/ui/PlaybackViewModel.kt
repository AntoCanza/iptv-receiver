package io.github.antocanza.iptvreceiver.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import io.github.antocanza.iptvreceiver.data.PlaybackProgress
import io.github.antocanza.iptvreceiver.data.TrackPreferences
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import io.github.antocanza.iptvreceiver.playback.PlaybackEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VideoScale { FIT, ZOOM, STRETCH }
enum class VideoAspect(val ratio: Float?) { AUTO(null), WIDE(16f / 9), CLASSIC(4f / 3), CINEMA(21f / 9) }
data class VideoDisplay(val scale: VideoScale = VideoScale.FIT, val aspect: VideoAspect = VideoAspect.AUTO)

class PlaybackViewModel(private val engine: PlaybackEngine, landscape: Boolean, startPositionMs: Long = 0,
    private val onProgress: ((PlaybackProgress) -> Unit)? = null) : ViewModel() {
    val player get() = engine.player
    val isLive get() = engine.isLive
    val recoveryState get() = engine.recoveryState
    val liveStats get() = engine.liveStats
    val keepScreenOn get() = engine.keepScreenOn
    private var lastLandscape = landscape
    private val mutableFullscreen = MutableStateFlow(landscape)
    val fullscreen = mutableFullscreen.asStateFlow()
    private val mutableDisplay = MutableStateFlow(VideoDisplay())
    val display = mutableDisplay.asStateFlow()
    internal var trackMemory: PlaybackTracks? = null
        private set

    internal fun bindTracks(preferences: TrackPreferences) {
        if (trackMemory == null) trackMemory = PlaybackTracks(player, preferences)
    }

    private var browser: LiveChannels? = null
    internal fun channels(repository: CatalogRepository, connection: ProviderConnection, current: CatalogItem,
        channels: List<CatalogItem>, previous: CatalogItem?): LiveChannels =
        browser ?: LiveChannels(viewModelScope, repository, connection, current, channels, previous).also { browser = it }

    fun dismissChannels(): Boolean = browser?.dismiss() == true

    private var started = false
    private var released = false
    private var skipJob: Job? = null
    private val pendingPosition = MutableStateFlow<Long?>(null)
    val seekPreview = pendingPosition.asStateFlow()
    private var progressJob: Job? = null
    private var lastProgress: PlaybackProgress? = null
    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) started = true
            progressJob?.cancel()
            if (isPlaying) progressJob = viewModelScope.launch {
                while (isActive) { saveProgress(); delay(5_000) }
            }
            saveProgress()
        }
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_TIMELINE_CHANGED)) saveProgress()
        }
    }

    init {
        if (startPositionMs > 0) player.seekTo(startPositionMs)
        if (onProgress != null) player.addListener(listener)
        engine.prepareAndPlay()
    }

    private fun saveProgress() {
        val callback = onProgress ?: return
        if (!started) return
        val progress = PlaybackProgress.checkpoint(player.currentPosition, player.duration, player.playbackState == Player.STATE_ENDED)
        if (progress != lastProgress) { lastProgress = progress; callback(progress) }
    }

    fun onOrientationChanged(landscape: Boolean) {
        if (lastLandscape != landscape) {
            lastLandscape = landscape
            mutableFullscreen.value = landscape
        }
    }

    fun setFullscreen(fullscreen: Boolean) { mutableFullscreen.value = fullscreen }
    fun setDisplay(display: VideoDisplay) { mutableDisplay.value = display }

    fun onHostStopped(changingConfigurations: Boolean) {
        if (!changingConfigurations) {
            dismissChannels()
            pause()
        }
    }

    val canSkip: Boolean get() = !released && !isLive && player.isCurrentMediaItemSeekable &&
        player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)

    // Repeated remote keys and touch transport buttons should not restart a download for every tap.
    fun skip(forward: Boolean) {
        if (!canSkip) return
        pendingPosition.value = skipPosition(pendingPosition.value ?: player.currentPosition, player.duration, forward)
        skipJob?.cancel()
        skipJob = viewModelScope.launch {
            delay(250)
            val target = pendingPosition.value ?: return@launch
            pendingPosition.value = null
            if (canSkip) player.seekTo(target)
        }
    }

    fun canGoLive(): Boolean {
        if (!isLive || !player.isCurrentMediaItemLive || !player.isCurrentMediaItemSeekable ||
            !player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)) return false
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return false
        val target = timeline.getWindow(player.currentMediaItemIndex, Timeline.Window()).defaultPositionMs
        return target > player.currentPosition + 1_500
    }

    fun goLive() {
        if (canGoLive()) {
            player.seekToDefaultPosition()
            player.play()
        }
    }

    private fun cancelSkip() {
        skipJob?.cancel()
        pendingPosition.value = null
    }

    fun pause() {
        if (released) return
        cancelSkip()
        saveProgress()
        engine.pause()
    }

    fun retry() {
        cancelSkip()
        engine.prepareAndPlay()
    }

    override fun onCleared() {
        released = true
        cancelSkip()
        saveProgress()
        progressJob?.cancel()
        if (onProgress != null) player.removeListener(listener)
        trackMemory?.release()
        dismissChannels()
        engine.release()
    }
}

internal fun skipPosition(position: Long, duration: Long, forward: Boolean): Long {
    val end = duration.takeIf { it >= 0 } ?: Long.MAX_VALUE
    return (position + if (forward) 10_000L else -10_000L).coerceIn(0L, end)
}
