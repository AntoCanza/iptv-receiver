package io.github.antocanza.iptvreceiver.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackToolbarTest {
    // Speed, subtitles, audio, display, guide, stream info and picture-in-picture.
    private val captions = listOf(20, 72, 42, 96, 60, 92, 116)

    @Test fun `narrow windows preserve all seven touch targets before adding text`() {
        for (width in listOf(296, 336, 355)) {
            assertEquals(List(7) { false }, playbackCaptionVisibility(width, 48, captions))
        }
        assertEquals(listOf(true) + List(6) { false }, playbackCaptionVisibility(356, 48, captions))
    }

    @Test fun `portrait prioritizes speed captions audio and display while landscape fits every label`() {
        assertEquals(List(4) { true } + List(3) { false }, playbackCaptionVisibility(600 - 24, 48, captions))
        assertEquals(List(7) { true }, playbackCaptionVisibility(1006 - 24, 48, captions))
    }

    @Test fun `long translations leave room for subsequent shorter labels`() {
        assertEquals(listOf(true, false, true), playbackCaptionVisibility(210, 48, listOf(24, 100, 42)))
    }
}
