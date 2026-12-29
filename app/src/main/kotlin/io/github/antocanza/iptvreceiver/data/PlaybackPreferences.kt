package io.github.antocanza.iptvreceiver.data

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val VOLUME_LEVELING = "volume_leveling"
private const val AUTOPLAY_NEXT = "autoplay_next"

/** Playback preferences belong to the device and apply to both streaming and downloads. */
internal class PlaybackPreferences(
    readBoolean: (String, Boolean) -> Boolean,
    private val writeBoolean: (String, Boolean) -> Unit
) {
    constructor(settings: SharedPreferences) : this(settings::getBoolean, { key, value ->
        settings.edit { putBoolean(key, value) }
    })

    private val mutableVolumeLeveling = MutableStateFlow(readBoolean(VOLUME_LEVELING, true))
    val volumeLevelingEnabled = mutableVolumeLeveling.asStateFlow()
    private val mutableAutoplayNext = MutableStateFlow(readBoolean(AUTOPLAY_NEXT, true))
    val autoplayNext = mutableAutoplayNext.asStateFlow()

    fun setAutoplayNext(enabled: Boolean) {
        writeBoolean(AUTOPLAY_NEXT, enabled)
        mutableAutoplayNext.value = enabled
    }

    fun setVolumeLevelingEnabled(enabled: Boolean) {
        writeBoolean(VOLUME_LEVELING, enabled)
        mutableVolumeLeveling.value = enabled
    }
}
