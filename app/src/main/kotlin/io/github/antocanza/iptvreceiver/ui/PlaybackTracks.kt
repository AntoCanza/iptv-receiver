package io.github.antocanza.iptvreceiver.ui

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import io.github.antocanza.iptvreceiver.data.SUBTITLES_OFF
import io.github.antocanza.iptvreceiver.data.TrackPreferences
import io.github.antocanza.iptvreceiver.data.trackLanguage

/** Preferences guide Media3 when tracks arrive or a fallback replaces the media item. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackTracks(private val player: Player, private val preferences: TrackPreferences) : Player.Listener {
    val forSeries get() = preferences.forSeries
    private val original = player.trackSelectionParameters

    init {
        player.addListener(this)
        restore()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem != null) restore()
    }

    private fun restore() {
        if (!player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).clearOverridesOfType(C.TRACK_TYPE_TEXT)
        preferences.preference(false)?.let { builder.setPreferredAudioLanguage(it) }
        preferences.preference(true)?.let { value ->
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, value == SUBTITLES_OFF)
            if (value != SUBTITLES_OFF) builder.setPreferredTextLanguage(value)
        }
        player.trackSelectionParameters = builder.build()
    }

    // Make the restored language visible in the picker while allowing Auto to remove the override.
    fun restoredSelection(type: Int, groups: List<Tracks.Group>): TrackSelectionOverride? {
        val language = preferences.preference(type == C.TRACK_TYPE_TEXT) ?: return null
        for (group in groups) for (index in 0 until group.length) {
            if (group.isTrackSelected(index) && trackLanguage(group.getTrackFormat(index).language) == language) {
                return TrackSelectionOverride(group.mediaTrackGroup, index)
            }
        }
        return null
    }

    fun select(type: Int, disabled: Boolean, selected: TrackSelectionOverride?) {
        if (!player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return
        val subtitles = type == C.TRACK_TYPE_TEXT
        val language = selected?.trackIndices?.firstOrNull()?.let { selected.mediaTrackGroup.getFormat(it).language }
        preferences.select(subtitles, disabled, selected == null, language)
        val stored = preferences.preference(subtitles)
        val off = subtitles && (disabled || (selected == null && stored == SUBTITLES_OFF))
        val builder = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, off)
        if (subtitles) {
            if (stored != null && stored != SUBTITLES_OFF) builder.setPreferredTextLanguage(stored)
            else builder.setPreferredTextLanguages(*original.preferredTextLanguages.toTypedArray())
        } else {
            if (stored != null) builder.setPreferredAudioLanguage(stored)
            else builder.setPreferredAudioLanguages(*original.preferredAudioLanguages.toTypedArray())
        }
        if (!off && selected != null) builder.setOverrideForType(selected)
        player.trackSelectionParameters = builder.build()
    }

    fun release() = player.removeListener(this)
}
