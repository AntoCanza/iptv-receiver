package io.github.antocanza.iptvreceiver.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import io.github.antocanza.iptvreceiver.data.InvalidStreamSchemeException
import io.github.antocanza.iptvreceiver.model.ProviderException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Lives with the retained player, so rotation cannot duplicate reconnects. All calls use its main thread. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class LivePlaybackRecovery(
    private val player: Player,
    private val isLive: Boolean,
    private val scope: CoroutineScope,
    private val canSwitchToTs: Boolean = false,
    private val nextVariant: (() -> Boolean)? = null,
    private val checkFiniteSource: (() -> Unit)? = null,
    private val reloadStream: (Boolean) -> Unit,
) : Player.Listener {
    private val mutableState = MutableStateFlow(PlaybackRecoveryState.NONE)
    val state = mutableState.asStateFlow()
    private var reconnectJob: Job? = null
    private var variantJob: Job? = null
    private var bufferingJob: Job? = null
    private var stablePlaybackJob: Job? = null
    private var attempts = 0
    private var released = false
    private var flowing = false
    var useTs = false
        private set
    var interruptions = 0
        private set
    var reconnects = 0
        private set

    init { player.addListener(this) }

    fun prepareAndPlay() {
        cancelPending()
        attempts = 0
        flowing = false
        useTs = false
        mutableState.value = PlaybackRecoveryState.NONE
        if (prepareSource()) player.play()
    }

    private fun prepareSource(): Boolean = try {
        if (isLive) reloadStream(useTs) else {
            checkFiniteSource?.invoke()
            player.prepare()
        }
        true
    } catch (_: ProviderException) {
        stopRejectedSource()
        false
    }

    private fun stopRejectedSource() {
        // A catalog refresh or policy change can revoke access between attempts.
        cancelPending()
        player.stop()
        mutableState.value = PlaybackRecoveryState.FAILED
    }

    fun pause() {
        cancelPending()
        mutableState.value = PlaybackRecoveryState.NONE
        player.pause()
    }

    fun release() {
        released = true
        cancelPending()
        player.removeListener(this)
    }

    override fun onPlayerError(error: PlaybackException) {
        if (released) return
        // An error takes precedence over a queued audio-only track notification.
        variantJob?.cancel()
        variantJob = null
        if (nextVariant != null && player.playWhenReady && canTryAlternative(error)) {
            tryAlternative { handleFailure(error) }
        } else handleFailure(error)
    }

    override fun onTracksChanged(tracks: Tracks) {
        if (nextVariant == null || released || !player.playWhenReady || player.playerError != null ||
            mutableState.value == PlaybackRecoveryState.FAILED) return
        // A player may report READY with audio only when all video tracks exceed the decoder.
        if (tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) {
            tryAlternative {}
        }
    }

    private fun tryAlternative(exhausted: () -> Unit) {
        if (variantJob != null) return
        variantJob = scope.launch {
            // Media3 dispatches IDLE immediately after the error, before a replacement can prepare.
            yield()
            variantJob = null
            if (!released && player.playWhenReady && !switchVariant()) exhausted()
        }
    }

    /** False means the quality list is exhausted and normal live recovery can proceed. */
    private fun switchVariant(): Boolean {
        val before = interruptions
        try {
            if (nextVariant?.invoke() != true) return false
        } catch (_: ProviderException) {
            stopRejectedSource()
            return true
        }
        reconnectJob?.cancel()
        reconnectJob = null
        attempts = 0
        mutableState.value = PlaybackRecoveryState.NONE
        if (isLive) {
            // Replacing the item can synchronously deliver BUFFERING, or remain in BUFFERING.
            if (flowing && interruptions == before) interruptions++
            flowing = false
            reconnects++
            bufferingJob?.cancel()
            bufferingJob = null
            if (player.playbackState == Player.STATE_BUFFERING) watchBuffering()
        }
        return true
    }

    private fun handleFailure(error: PlaybackException) {
        if (!isLive) return
        val tryAlternate = canSwitchToTs && !useTs && error.errorCode in setOf(
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        )
        if (isRetryable(error, tryAlternate)) reconnect(switchToTs = tryAlternate) else {
            cancelPending()
            mutableState.value = PlaybackRecoveryState.FAILED
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (!isLive || released) return
        bufferingJob?.cancel()
        bufferingJob = null
        when (playbackState) {
            Player.STATE_IDLE -> Unit // An error's queued reconnect must survive its IDLE event.
            Player.STATE_ENDED -> if (nextVariant != null && player.playWhenReady) tryAlternative { reconnect() } else reconnect()
            Player.STATE_BUFFERING -> {
                if (flowing && player.playWhenReady) interruptions++
                flowing = false
                watchBuffering()
            }
            Player.STATE_READY -> {
                reconnectJob?.cancel()
                reconnectJob = null
                mutableState.value = PlaybackRecoveryState.NONE
            }
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!isLive || released) return
        if (!playWhenReady) {
            flowing = false
            cancelPending()
            mutableState.value = PlaybackRecoveryState.NONE
        } else when (player.playbackState) {
            Player.STATE_IDLE, Player.STATE_READY -> Unit
            Player.STATE_ENDED -> reconnect()
            Player.STATE_BUFFERING -> watchBuffering()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isLive || released) return
        stablePlaybackJob?.cancel()
        stablePlaybackJob = null
        if (isPlaying) {
            flowing = true
            // Brief READY transitions during an outage must not create an unlimited retry loop.
            stablePlaybackJob = scope.launch {
                var previous = player.currentPosition
                var moving = 0L
                while (player.isPlaying) {
                    delay(SAMPLE_MS)
                    val position = player.currentPosition
                    if (position == previous && player.totalBufferedDuration >= PLAYABLE_MS) {
                        // Some hardware decoders stop advancing while still reporting READY.
                        reconnect(switchToTs = true)
                        break
                    }
                    moving = if (position != previous) moving + SAMPLE_MS else 0L
                    if (moving >= STABLE_PLAYBACK_MS) attempts = 0
                    previous = position
                }
            }
        }
    }

    private fun watchBuffering() {
        if (!player.playWhenReady || bufferingJob != null || reconnectJob != null ||
            mutableState.value == PlaybackRecoveryState.FAILED) return
        bufferingJob = scope.launch {
            var buffered = player.totalBufferedDuration
            var idle = 0L
            while (idle < BUFFERING_TIMEOUT_MS) {
                delay(SAMPLE_MS)
                val next = player.totalBufferedDuration
                idle = if (next > buffered) 0 else idle + SAMPLE_MS
                buffered = next
            }
            bufferingJob = null
            if (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) {
                reconnect(switchToTs = buffered >= PLAYABLE_MS, stalledBuffer = buffered)
            }
        }
    }

    private fun reconnect(switchToTs: Boolean = false, stalledBuffer: Long? = null) {
        if (released || !player.playWhenReady || reconnectJob != null) return
        bufferingJob?.cancel()
        bufferingJob = null
        stablePlaybackJob?.cancel()
        stablePlaybackJob = null
        if (attempts >= RETRY_DELAYS_MS.size) {
            mutableState.value = PlaybackRecoveryState.FAILED
            return
        }
        val alternate = canSwitchToTs && !useTs && (switchToTs || attempts >= 2)
        val retryDelay = RETRY_DELAYS_MS[attempts++]
        val stoppedAt = if (player.isPlaying) player.currentPosition else null
        mutableState.value = PlaybackRecoveryState.RECONNECTING
        reconnectJob = scope.launch {
            // Defer mutations until Media3 has finished delivering its error -> IDLE events.
            delay(retryDelay)
            reconnectJob = null
            if (!released && player.playWhenReady) {
                if (stalledBuffer != null && player.playbackState == Player.STATE_BUFFERING &&
                    player.totalBufferedDuration > stalledBuffer) {
                    attempts--
                    mutableState.value = PlaybackRecoveryState.NONE
                    watchBuffering()
                    return@launch
                }
                if (stoppedAt != null && player.isPlaying && player.currentPosition != stoppedAt) {
                    attempts--
                    mutableState.value = PlaybackRecoveryState.NONE
                    onIsPlayingChanged(true)
                    return@launch
                }
                // Do not discard buffered media for a lower quality if loading has just resumed.
                if (stalledBuffer != null && switchVariant()) return@launch
                if (alternate) useTs = true
                if (flowing) interruptions++
                flowing = false
                reconnects++
                // Recreate the source at its default position. prepare() alone can retain EOF or
                // a stale HLS playlist; resuming a progressive live stream's byte offset also fails.
                if (!prepareSource()) return@launch
                if (player.playbackState == Player.STATE_BUFFERING) watchBuffering()
            }
        }
    }

    private fun cancelPending() {
        variantJob?.cancel()
        variantJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        bufferingJob?.cancel()
        bufferingJob = null
        stablePlaybackJob?.cancel()
        stablePlaybackJob = null
    }

    private fun isRetryable(error: PlaybackException, tryAlternate: Boolean = false): Boolean {
        val causes = generateSequence(error as Throwable) { it.cause }.toList()
        if (causes.any { it is InvalidStreamSchemeException || it is SSLHandshakeException ||
            it is SSLPeerUnverifiedException || it is CertificateException }) return false
        val response = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        if (response != null) return response.responseCode in setOf(404, 408, 410, 429) || response.responseCode in 500..599
        return tryAlternate || error.errorCode in setOf(
            PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        )
    }

    private fun canTryAlternative(error: PlaybackException): Boolean {
        val causes = generateSequence(error as Throwable) { it.cause }.toList()
        if (causes.any { it is InvalidStreamSchemeException || it is javax.net.ssl.SSLException ||
            it is CertificateException }) return false
        val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        if (http != null) return http.responseCode in setOf(404, 408, 410) || http.responseCode in 500..599
        return isRetryable(error) || error.errorCode in setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        )
    }

    private companion object {
        val RETRY_DELAYS_MS = longArrayOf(1_000, 2_000, 4_000, 8_000, 8_000)
        const val BUFFERING_TIMEOUT_MS = 30_000L
        const val SAMPLE_MS = 5_000L
        const val PLAYABLE_MS = 3_000L
        const val STABLE_PLAYBACK_MS = 10_000L
    }
}
