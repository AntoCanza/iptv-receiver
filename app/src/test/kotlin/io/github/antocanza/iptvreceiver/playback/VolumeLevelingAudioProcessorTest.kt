package io.github.antocanza.iptvreceiver.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.util.UnstableApi
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@androidx.annotation.OptIn(UnstableApi::class)
class VolumeLevelingAudioProcessorTest {
    private val peakLimit = (32_768 * 10.0.pow(-9.0 / 20)).roundToInt() + 1

    @Test fun `unsupported PCM encodings leave the processor inactive`() {
        val processor = VolumeLevelingAudioProcessor()
        for (encoding in listOf(C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_8BIT)) {
            assertEquals(AudioFormat.NOT_SET, processor.configure(AudioFormat(48_000, 2, encoding)))
            assertFalse(processor.isActive)
        }
    }

    @Test fun `silence and background below the noise gate pass unchanged across rates and channel counts`() {
        for (rate in listOf(8_000, 44_100, 48_000)) for (channels in listOf(1, 2, 6)) {
            val quiet = ShortArray((rate / 2 + 1) * channels) { i ->
                if (i < rate / 10 * channels) 0 else (i * 17 % 41 - 20).toShort()
            }
            assertArrayEquals(quiet, processor(rate, channels).process(quiet, channels, blockFrames = 7))
        }
    }

    @Test fun `end of stream retains the first and last peaks of a clip shorter than the lookahead`() {
        val clip = shortArrayOf(Short.MAX_VALUE, 0, 0, Short.MIN_VALUE)
        val result = processor().process(clip, blockFrames = 1)
        assertTrue(result.first().toInt() in 1..peakLimit)
        assertTrue(result.last().toInt() in -peakLimit..-1)
        assertEquals(0, result[1].toInt())
        assertEquals(0, result[2].toInt())
        assertArrayEquals(shortArrayOf(17), processor().process(shortArrayOf(17)))
        assertArrayEquals(shortArrayOf(), processor().process(shortArrayOf()))
    }

    @Test fun `Media3 drains the lookahead when polling with empty input after end of stream`() {
        val pipeline = AudioProcessingPipeline(ImmutableList.of(VolumeLevelingAudioProcessor()))
        pipeline.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        pipeline.flush(StreamMetadata.DEFAULT)
        val input = shortArrayOf(12, -4, 17)
        pipeline.queueInput(pcm(input))
        assertFalse(pipeline.output.hasRemaining())
        pipeline.queueEndOfStream()
        val output = pipeline.output
        assertEquals(input.size * Short.SIZE_BYTES, output.remaining())
        for (sample in input) assertEquals(sample, output.short)
        assertTrue(pipeline.isEnded)
    }

    @Test fun `end of stream does not overwrite the buffer still being written to AudioTrack`() {
        val pipeline = AudioProcessingPipeline(ImmutableList.of(VolumeLevelingAudioProcessor()))
        pipeline.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        pipeline.flush(StreamMetadata.DEFAULT)
        val input = ShortArray(12_000) { (it * 17 % 41 - 20).toShort() }
        pipeline.queueInput(pcm(input))
        val first = pipeline.output
        val firstSamples = first.remaining() / Short.SIZE_BYTES
        assertTrue(firstSamples in 18 until input.size)
        repeat(17) { assertEquals(input[it], first.short) }
        pipeline.queueEndOfStream()
        assertEquals((firstSamples - 17) * Short.SIZE_BYTES, first.remaining())
        for (i in 17 until firstSamples) assertEquals(input[i], first.short)
        assertFalse(pipeline.isEnded)
        val tail = pipeline.output
        assertEquals((input.size - firstSamples) * Short.SIZE_BYTES, tail.remaining())
        for (i in firstSamples until input.size) assertEquals(input[i], tail.short)
        assertTrue(pipeline.isEnded)
    }

    @Test fun `quiet to loud to quiet stays within two dB across active 400 ms windows`() {
        assertLeveledSteps(loudFirst = false)
    }

    @Test fun `loud first playback and recovery stay within two dB across active 400 ms windows`() {
        assertLeveledSteps(loudFirst = true)
    }

    @Test fun `full scale transients during boosted speech stay below the peak ceiling without filling silence`() {
        val rate = 48_000
        val amplitude = sinePeak(-40)
        val input = ShortArray(2 * rate) { i ->
            if (i in rate / 4 until rate * 7 / 4) tone(i, rate, amplitude) else 0
        }
        input[rate / 2] = Short.MAX_VALUE
        input.fill(Short.MIN_VALUE, rate, rate + rate / 1_000)
        val output = processor(rate).process(input)
        assertTrue(output.all { abs(it.toInt()) <= peakLimit })
        assertTrue(output[rate / 2] > 0)
        assertTrue(output[rate] < 0)
        assertEquals(0.0, rms(output, 0, rate / 4), 0.0)
        assertEquals(0.0, rms(output, rate * 7 / 4, rate / 4), 0.0)
    }

    @Test fun `peak on the last channel reduces all channels by the same gain`() {
        for (channels in listOf(2, 6)) {
            val samples = ShortArray(12_000 * channels) { i ->
                val sign = if (i / channels % 2 == 0) 1 else -1
                (sign * if (i % channels == channels - 1) 24_000 else -3_000).toShort()
            }
            val result = processor(channels = channels).process(samples, channels)
            for (frame in result.indices step channels) {
                val loud = result[frame + channels - 1].toInt()
                assertTrue(abs(loud) in 1..peakLimit)
                for (other in frame until frame + channels - 1) {
                    assertTrue(abs(loud + 8 * result[other]) <= 9)
                }
            }
        }
    }

    @Test fun `frame sized and contiguous buffers give identical stereo samples including the tail`() {
        val samples = ShortArray(16_386) { (it * 919).toShort() }
        val whole = processor(44_100, 2).process(samples, 2, blockFrames = samples.size / 2)
        val split = processor(44_100, 2).process(samples, 2, blockFrames = 1)
        assertArrayEquals(whole, split)
    }

    @Test fun `split sample bytes preserve channel order and repeated drain cannot emit duplicate frames`() {
        val processor = processor(channels = 2)
        val input = shortArrayOf(12, -4, -13, 10, -11, 7)
        val data = pcm(input)
        for (limit in listOf(1, 2, 5, 6, 12)) {
            data.limit(limit)
            processor.queueInput(data)
            assertFalse(data.hasRemaining())
            assertFalse(processor.output.hasRemaining())
        }
        processor.queueEndOfStream()
        val output = processor.output
        for (sample in input) assertEquals(sample, output.short)
        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
        assertFalse(processor.output.hasRemaining())
    }

    @Test fun `seek flush discards pending peaks and reset permits another format`() {
        val processor = processor()
        processor.queueInput(pcm(ShortArray(12_000) { Short.MAX_VALUE }))
        processor.flush(StreamMetadata.DEFAULT)
        assertFalse(processor.output.hasRemaining())
        val quiet = shortArrayOf(11, -12, -4, 15)
        assertArrayEquals(quiet, processor.process(quiet))
        processor.reset()
        assertFalse(processor.isActive)
        assertFalse(processor.isEnded)
        val stereo = AudioFormat(8_000, 2, C.ENCODING_PCM_16BIT)
        assertEquals(stereo, processor.configure(stereo))
        processor.flush(StreamMetadata.DEFAULT)
        assertArrayEquals(quiet, processor.process(quiet, channels = 2))
    }

    private fun processor(rate: Int = 48_000, channels: Int = 1) = VolumeLevelingAudioProcessor().apply {
        val format = AudioFormat(rate, channels, C.ENCODING_PCM_16BIT)
        assertEquals(format, configure(format))
        assertTrue(isActive)
        flush(StreamMetadata.DEFAULT)
    }

    private fun pcm(samples: ShortArray): ByteBuffer =
        ByteBuffer.allocateDirect(samples.size * Short.SIZE_BYTES).order(ByteOrder.nativeOrder()).apply {
            asShortBuffer().put(samples)
        }

    private fun AudioProcessor.process(samples: ShortArray, channels: Int = 1, blockFrames: Int = 257): ShortArray {
        val source = pcm(samples)
        val result = ShortArray(samples.size)
        val frameBytes = channels * Short.SIZE_BYTES
        var written = 0
        fun drain() {
            val buffer = output
            assertEquals(0, buffer.remaining() % frameBytes)
            while (buffer.hasRemaining()) result[written++] = buffer.short
        }
        while (source.position() < source.capacity()) {
            source.limit(minOf(source.capacity(), source.position() + blockFrames * frameBytes))
            queueInput(source)
            assertFalse(source.hasRemaining())
            drain()
        }
        assertFalse(isEnded)
        queueEndOfStream()
        drain()
        assertTrue(isEnded)
        assertFalse(output.hasRemaining())
        assertEquals(samples.size, written)
        return result
    }

    private fun assertLeveledSteps(loudFirst: Boolean) {
        for (rate in listOf(8_000, 44_100, 48_000)) for ((low, high) in listOf(-36 to -12, -30 to -6, -40 to -28)) {
            val levels = if (loudFirst) listOf(high, low, high) else listOf(low, high, low)
            val amplitudes = levels.map(::sinePeak)
            val input = ShortArray(rate * levels.size) { i -> tone(i, rate, amplitudes[i / rate]) }
            val output = processor(rate).process(input)
            // Include startup, windows spanning each transition and the first 400 ms on each side.
            val window = rate * 4 / 10
            val measured = (0..output.size - window step rate / 10).map { start ->
                20 * log10(rms(output, start, window) / 32_768)
            }
            val spread = measured.max() - measured.min()
            val detail = "$levels dBFS at $rate Hz, spread $spread dB, windows $measured"
            assertTrue(detail, spread <= 2.0)
            assertEquals(detail, -28.0, measured.average(), 1.0)
            assertTrue(detail, output.all { abs(it.toInt()) <= peakLimit })
        }
    }

    private fun sinePeak(rmsDbfs: Int) = (32_768 * sqrt(2.0) * 10.0.pow(rmsDbfs / 20.0)).roundToInt()

    private fun tone(i: Int, rate: Int, amplitude: Int) =
        (amplitude * sin(2 * PI * 400 * i / rate)).roundToInt().toShort()

    private fun rms(samples: ShortArray, start: Int, count: Int): Double =
        sqrt((start until start + count).sumOf { samples[it].toDouble() * samples[it] } / count)
}
