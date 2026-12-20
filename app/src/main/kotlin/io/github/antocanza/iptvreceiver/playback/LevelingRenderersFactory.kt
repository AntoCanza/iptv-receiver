package io.github.antocanza.iptvreceiver.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

@androidx.annotation.OptIn(UnstableApi::class)
internal class LevelingRenderersFactory(
    context: Context,
    private val createProcessor: () -> AudioProcessor = ::VolumeLevelingAudioProcessor,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink {
        val sink = DefaultAudioSink.Builder(context)
            // Media3 runs custom processors only on the integer PCM path.
            .setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioProcessors(arrayOf(createProcessor()))
            .build()
        return PcmPreferredAudioSink(context, sink)
    }

    private class PcmPreferredAudioSink(private val context: Context, sink: AudioSink) : ForwardingAudioSink(sink) {
        override fun getFormatOffloadSupport(format: Format) = AudioOffloadSupport.DEFAULT_UNSUPPORTED

        override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

        override fun getFormatSupport(format: Format): Int {
            val support = super.getFormatSupport(format)
            if (support == AudioSink.SINK_FORMAT_UNSUPPORTED || format.sampleMimeType == MimeTypes.AUDIO_RAW ||
                format.sampleMimeType == null || format.cryptoType != C.CRYPTO_TYPE_NONE
            ) return support

            // Hide passthrough from the renderer only if this device can play the decoded track.
            val pcm = Util.getPcmFormat(C.ENCODING_PCM_16BIT, format.channelCount, format.sampleRate)
            if (!super.supportsFormat(pcm)) return support
            val canDecode = try {
                MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, format, false, false)
                    .any { it.isFormatSupported(context, format) }
            } catch (_: MediaCodecUtil.DecoderQueryException) {
                false
            }
            return if (canDecode) AudioSink.SINK_FORMAT_UNSUPPORTED else support
        }
    }
}
