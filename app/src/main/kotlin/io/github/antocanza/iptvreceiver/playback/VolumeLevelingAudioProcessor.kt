package io.github.antocanza.iptvreceiver.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/** One leveler per sink. The PCM channel layout, sample rate and frame count stay unchanged. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class VolumeLevelingAudioProcessor : BaseAudioProcessor() {
    private var leveler: PcmLeveler? = null
    private var tailPending = false

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.sampleRate > 0 &&
            inputAudioFormat.channelCount > 0) inputAudioFormat else AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: StreamMetadata) {
        // Never carry samples or a learned level across a seek, track change or live reconnect.
        tailPending = false
        leveler = if (isActive) PcmLeveler(inputAudioFormat.sampleRate, inputAudioFormat.channelCount) else null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // AudioProcessingPipeline polls with empty input before collecting the final output.
        if (!inputBuffer.hasRemaining()) return
        val processor = checkNotNull(leveler)
        val frameSize = inputAudioFormat.bytesPerFrame
        val partial = processor.partialFrame
        val frames = (partial.position() + inputBuffer.remaining()) / frameSize
        val output = replaceOutputBuffer(frames * frameSize)
        if (partial.position() != 0) {
            while (partial.hasRemaining() && inputBuffer.hasRemaining()) partial.put(inputBuffer.get())
            if (!partial.hasRemaining()) {
                partial.flip()
                processor.processFrame(partial, output)
                partial.clear()
            }
        }
        while (inputBuffer.remaining() >= frameSize) processor.processFrame(inputBuffer, output)
        if (inputBuffer.hasRemaining()) partial.put(inputBuffer)
        output.flip()
    }

    override fun onQueueEndOfStream() {
        // The sink may still be writing our last returned buffer. Do not reuse it until the
        // pipeline asks for more output, or a partial AudioTrack write would lose samples.
        tailPending = (leveler?.bufferedFrames ?: 0) > 0
    }

    override fun getOutput(): ByteBuffer {
        if (tailPending && !hasPendingOutput()) {
            val processor = checkNotNull(leveler)
            val output = replaceOutputBuffer(processor.bufferedFrames * inputAudioFormat.bytesPerFrame)
            // Pad only the detector, including for clips shorter than the lookahead.
            repeat(processor.lookahead) { processor.processFrame(null, output) }
            output.flip()
            tailPending = false
            leveler = null
        }
        return super.getOutput()
    }

    override fun isEnded(): Boolean = !tailPending && super.isEnded()

    override fun onReset() {
        leveler = null
        tailPending = false
    }
}

private const val FULL_SCALE = 32768.0
private const val TARGET_DBFS = -28.0
private const val MAX_BOOST_DB = 14.0
private const val GATE_CLOSED_DBFS = -55.0
private const val GATE_OPEN_DBFS = -44.0
private const val RATIO = 48.0
private val dbToExponent = ln(10.0) / 20
private val peakCeiling = FULL_SCALE * exp(-9 * dbToExponent)

private class PcmLeveler(rate: Int, private val channels: Int) {
    val partialFrame: ByteBuffer = ByteBuffer.allocate(channels * Short.SIZE_BYTES).order(ByteOrder.nativeOrder())
    private val analysisFrames = (rate * 0.050).roundToInt().coerceAtLeast(1)
    private val limiterFrames = (rate * 0.005).roundToInt().coerceAtLeast(1)
    val lookahead = analysisFrames + limiterFrames
    var bufferedFrames = 0
        private set

    // Two moving averages give a triangular 100 ms RMS window centered on the sample we
    // are about to level. The same envelope controls all channels. It sees a loud onset
    // before playback and stops attenuating promptly when dialogue resumes.
    private val analysisDelay = ShortArray(analysisFrames * channels)
    private var analysisCursor = 0
    private val frame = ShortArray(channels)
    private val power = MovingAverage(analysisFrames + 1)
    private val envelope = MovingAverage(analysisFrames + 1)

    // The peak detector rises immediately. Smoothing over the lookahead brings the gain down
    // before a transient. Normalize by the exponential decay sum so even a single sample
    // gets its full required reduction. All ring updates take constant time per channel.
    private val delay = FloatArray(limiterFrames * channels)
    private var cursor = 0
    private val peakDecay = exp(-1 / (rate * 0.032))
    private val peakWeight = (1 - exp(-(limiterFrames + 1) / (rate * 0.032))) / (1 - peakDecay)
    private val peakHistory = DoubleArray(limiterFrames)
    private var peakEnvelope = 0.0
    private var peakSum = 0.0

    fun processFrame(input: ByteBuffer?, output: ByteBuffer) {
        var energy = 0.0
        var peak = 0
        val delayed = analysisCursor * channels
        for (c in 0 until channels) {
            val sample = input?.short ?: 0.toShort()
            energy += sample.toDouble() * sample
            frame[c] = analysisDelay[delayed + c]
            peak = max(peak, abs(frame[c].toInt()))
            analysisDelay[delayed + c] = sample
        }
        if (++analysisCursor == analysisFrames) analysisCursor = 0
        val meanPower = envelope.add(power.add(energy / (channels * FULL_SCALE * FULL_SCALE)))
        val gain = levelingGain(meanPower)
        val compressedPeak = peak * gain
        val drop = if (compressedPeak > peakCeiling) 1 - peakCeiling / compressedPeak else 0.0
        peakEnvelope = max(drop, peakEnvelope * peakDecay)
        peakSum += peakEnvelope
        val limiterGain = (1 - peakSum / peakWeight).coerceIn(0.0, 1.0)
        peakSum -= peakHistory[cursor]
        peakHistory[cursor] = peakEnvelope

        val offset = cursor * channels
        if (bufferedFrames == lookahead) {
            for (c in 0 until channels) output.putShort((delay[offset + c] * limiterGain).roundToInt().toShort())
        } else bufferedFrames++
        for (c in 0 until channels) delay[offset + c] = (frame[c] * gain).toFloat()
        if (++cursor == limiterFrames) cursor = 0
    }

    private fun levelingGain(meanPower: Double): Double {
        val db = 10 * log10(meanPower.coerceAtLeast(1e-12))
        if (db <= GATE_CLOSED_DBFS) return 1.0
        // Leave headroom inside the 2 dB active-window target for changes of level and
        // transient limiting. Fade in positive gain above the noise floor to avoid a hard gate.
        val correction = ((TARGET_DBFS - db) * (1 - 1 / RATIO)).coerceAtMost(MAX_BOOST_DB)
        val t = ((db - GATE_CLOSED_DBFS) / (GATE_OPEN_DBFS - GATE_CLOSED_DBFS)).coerceAtMost(1.0)
        return exp(correction * t * t * (3 - 2 * t) * dbToExponent)
    }
}

private class MovingAverage(size: Int) {
    private val values = DoubleArray(size)
    private var position = 0
    private var sum = 0.0

    fun add(value: Double): Double {
        sum += value - values[position]
        values[position] = value
        if (++position == values.size) position = 0
        return sum / values.size
    }
}
