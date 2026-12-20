package io.github.antocanza.iptvreceiver

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import io.github.antocanza.iptvreceiver.playback.ExoPlaybackEngine
import io.github.antocanza.iptvreceiver.playback.LevelingRenderersFactory
import io.github.antocanza.iptvreceiver.playback.VolumeLevelingAudioProcessor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Synthetic stereo input only. Read PCM in the renderer before the player volume (muted). */
@androidx.annotation.OptIn(UnstableApi::class)
internal class LevelingDeviceChecks(
    private val context: Context,
    private val onMain: (() -> Unit) -> Unit,
    private val waitUntil: (() -> Boolean) -> Unit,
    private val status: (String) -> Unit,
    private val passed: (String) -> Unit,
) {
    private val rate = 48_000
    // Each second is one tone at the specified RMS level. The impulse is at a zero crossing.
    private val levelsDb = listOf(-36, -12, -36, -28, -16, -28)
    private val frames = levelsDb.size * rate
    private val impulseFrame = rate / 4
    private val fullScale = 32_768.0
    val wav = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + frames * 4); put("WAVEfmt ".toByteArray()); putInt(16)
        putShort(1); putShort(2); putInt(rate); putInt(rate * 4); putShort(4); putShort(16)
        put("data".toByteArray()); putInt(frames * 4)
        val amplitudes = levelsDb.map { fullScale * sqrt(2.0) * 10.0.pow(it / 20.0) }
        repeat(frames) { i ->
            val amplitude = amplitudes[i / rate]
            val sample = (amplitude * sin(2 * PI * 400 * i / rate)).roundToInt().toShort()
            putShort(sample)
            putShort(if (i == impulseFrame) Short.MIN_VALUE else sample)
        }
    }.array()

    fun run(base: String) {
        val url = "$base/leveling.wav"
        val output = ShortArray(frames * 2)
        var count = 0
        val factory = LevelingRenderersFactory(context) {
            val processor = VolumeLevelingAudioProcessor()
            object : AudioProcessor by processor {
                // Kotlin delegation does not forward the interface's default flush implementation.
                override fun flush(streamMetadata: AudioProcessor.StreamMetadata) = processor.flush(streamMetadata)

                override fun getOutput(): ByteBuffer = processor.output.also { data ->
                    val samples = data.asShortBuffer()
                    val length = samples.remaining()
                    samples.get(output, count, length)
                    count += length
                }
            }
        }
        lateinit var player: ExoPlayer
        onMain {
            player = ExoPlayer.Builder(context, factory).build()
            player.volume = 0f
            player.setMediaItem(MediaItem.fromUri(url))
            player.prepare()
            player.play()
        }
        try {
            waitUntil { player.playbackState == Player.STATE_ENDED || player.playerError != null }
            onMain { check(player.playerError == null) }
        } finally { onMain { player.release() } }
        status("Synthetic stereo PCM sample count=$count")
        check(count == output.size)
        verifyLevels(output)

        val file = File.createTempFile("leveling-", ".wav", context.cacheDir)
        try {
            file.writeBytes(wav)
            for (enabled in listOf(false, true)) {
                lateinit var engine: ExoPlaybackEngine
                onMain {
                    engine = ExoPlaybackEngine(context, PlaybackSource("offline", "Test", false),
                        localUri = Uri.fromFile(file), volumeLevelingEnabled = enabled)
                    engine.player.volume = 0f
                    engine.prepareAndPlay()
                }
                try {
                    waitUntil { engine.player.isPlaying && engine.player.currentPosition >= 100 }
                    onMain {
                        check(engine.player.isCurrentMediaItemSeekable)
                        engine.player.seekTo(800)
                        engine.player.setPlaybackSpeed(1.25f)
                        check(engine.player.playbackParameters.speed == 1.25f)
                    }
                    waitUntil { engine.player.playbackState == Player.STATE_ENDED || engine.player.playerError != null }
                    onMain { check(engine.player.playerError == null && engine.player.duration == levelsDb.size * 1_000L) }
                    passed("Local playback, seek, 1.25x and end of stream with leveling=$enabled")
                } finally { onMain { engine.release() } }
            }
        } finally { file.delete() }
    }

    private fun verifyLevels(output: ShortArray) {
        // Prefix sums cover every 400 ms window, including those straddling a level change.
        val energy = LongArray(frames + 1)
        repeat(frames) { i ->
            val left = output[2 * i].toLong()
            val right = output[2 * i + 1].toLong()
            energy[i + 1] = energy[i] + left * left + right * right
        }
        val window = rate * 400 / 1_000
        fun rmsDb(start: Int) = 10 * log10((energy[start + window] - energy[start]) / (2 * window * fullScale * fullScale))
        val stable = levelsDb.indices.map { rmsDb(it * rate + rate / 2) }
        val windows = 0..(frames - window)
        val loudest = windows.maxOf(::rmsDb)
        val quietest = windows.minOf(::rmsDb)
        val gap = loudest - stable.min()
        val peak = output.maxOf { abs(it.toInt()) }
        val impulse = output[2 * impulseFrame + 1].toInt()
        fun db(value: Double) = String.format(Locale.ROOT, "%.3f", value)
        status("400 ms stereo RMS dBFS, quiet/loud/recovered input=$levelsDb, stable output=${stable.map(::db)}")
        status("Window range=${db(quietest)}..${db(loudest)} dBFS, max-min=${db(loudest - quietest)} dB, " +
            "loudest minus quietest stable=${db(gap)} dB, " +
            "peak=${db(20 * log10(peak / fullScale))} dBFS ($peak), right impulse=$impulse")
        check(stable.all { abs(it - (-28.0)) <= 2.0 })
        check(gap <= 2.0)
        check(loudest - quietest <= 2.0)
        check(peak <= (fullScale * 10.0.pow(-9.0 / 20)).roundToInt())
        check(impulse < 0 && output[2 * impulseFrame].toInt() == 0)
        passed("HTTP PCM16 stereo, $frames frames, both level changes and recovery within 2 dB")
    }
}
