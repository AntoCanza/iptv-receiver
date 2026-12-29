package io.github.antocanza.iptvreceiver.data

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.view.Display
import java.util.concurrent.ConcurrentHashMap

/** Probe only resolutions that occur in a real group. All probes run on the catalog worker. */
internal class DeviceQuality(private val context: Context) : (Int, String?) -> Boolean {
    private val height by lazy {
        val mode = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        if (mode == null) 1080 else minOf(mode.physicalHeight, mode.physicalWidth).coerceAtLeast(720)
    }
    private val decoders by lazy {
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
        } catch (_: RuntimeException) {
            emptyList()
        }
    }
    private val results = ConcurrentHashMap<Pair<Int, String?>, Boolean>()

    override fun invoke(pixels: Int, mime: String?): Boolean = results.computeIfAbsent(pixels to mime) {
        if (pixels > height) return@computeIfAbsent false
        if (decoders.isEmpty()) return@computeIfAbsent pixels <= 1080
        val formats = if (mime != null) listOf(mime) else listOf("video/avc", "video/hevc", "video/av01")
        val width = when (pixels) {
            2160 -> 3840
            1080 -> 1920
            720 -> 1280
            else -> 720
        }
        decoders.any { codec ->
            formats.any { format ->
                try {
                    format in codec.supportedTypes &&
                        codec.getCapabilitiesForType(format).videoCapabilities?.isSizeSupported(width, pixels) == true
                } catch (_: RuntimeException) {
                    false
                }
            }
        }
    }
}
