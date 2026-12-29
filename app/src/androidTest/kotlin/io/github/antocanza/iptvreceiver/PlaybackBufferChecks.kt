package io.github.antocanza.iptvreceiver

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import io.github.antocanza.iptvreceiver.playback.playbackLoadControl

/** Exercise Media3's loading decisions without waiting for a real stream to fill or drain. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun checkPlaybackBuffers(passed: (String) -> Unit) {
    fun verify(label: String, uri: String, live: Boolean, startUs: Long, resumeUs: Long) {
        val control = playbackLoadControl(live)
        val player = PlayerId.UNSET
        val timeline = SinglePeriodTimeline(180_000_000L, true, false, false, null, MediaItem.fromUri(uri))
        val period = MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0))
        fun parameters(bufferUs: Long, rebuffering: Boolean = false) = LoadControl.Parameters(
            player, timeline, period, 0L, bufferUs, 1f, true, rebuffering, C.TIME_UNSET, C.TIME_UNSET,
        )
        control.onPrepared(player)
        try {
            // Media3 keeps the previous loading decision between the low and high watermarks.
            check(control.shouldContinueLoading(parameters(59_999_999L)))
            val highUs = if (live) 120_000_000L else 90_000_000L
            check(control.shouldContinueLoading(parameters(highUs - 1)))
            check(!control.shouldContinueLoading(parameters(highUs)))
            check(!control.shouldContinueLoading(parameters(60_000_000L)))
            check(control.shouldContinueLoading(parameters(59_999_999L)))
            check(!control.shouldStartPlayback(parameters(startUs - 1)))
            check(control.shouldStartPlayback(parameters(startUs)))
            check(!control.shouldStartPlayback(parameters(resumeUs - 1, rebuffering = true)))
            check(control.shouldStartPlayback(parameters(resumeUs, rebuffering = true)))
            passed("$label uses a 60–${highUs / 1_000_000} s buffer and preserves startup and resume thresholds")
        } finally {
            control.onReleased(player)
        }
    }

    verify("Live", "https://example.invalid/channel.m3u8", true, 1_500_000L, 4_000_000L)
    verify("On demand", "https://example.invalid/video.mp4", false, 1_000_000L, 2_000_000L)
    verify("Private download", "file:///test.mp4", false, 1_000_000L, 1_000_000L)
    verify("Shared download", "content://example.invalid/test", false, 1_000_000L, 1_000_000L)
}
