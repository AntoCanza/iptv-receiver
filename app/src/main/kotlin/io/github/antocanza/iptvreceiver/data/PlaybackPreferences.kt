package io.github.antocanza.iptvreceiver.data

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val VOLUME_LEVELING = "volume_leveling"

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

    fun setVolumeLevelingEnabled(enabled: Boolean) {
        writeBoolean(VOLUME_LEVELING, enabled)
        mutableVolumeLeveling.value = enabled
    }
}
