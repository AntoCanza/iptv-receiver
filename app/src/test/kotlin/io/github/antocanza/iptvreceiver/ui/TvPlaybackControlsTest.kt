package io.github.antocanza.iptvreceiver.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvPlaybackControlsTest {
    @Test fun `the first OK toggles playback but never hijacks a toolbar action`() {
        for (code in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            assertEquals(TvTransport.TOGGLE, tvTransport(code, inTools = false))
            assertNull(tvTransport(code, inTools = true))
        }
    }

    @Test fun `arrows seek on video and move between tools on the toolbar`() {
        assertEquals(TvTransport.BACKWARD, tvTransport(KeyEvent.KEYCODE_DPAD_LEFT, inTools = false))
        assertEquals(TvTransport.FORWARD, tvTransport(KeyEvent.KEYCODE_DPAD_RIGHT, inTools = false))
        assertEquals(TvTransport.TOOLS, tvTransport(KeyEvent.KEYCODE_DPAD_UP, inTools = false))
        assertNull(tvTransport(KeyEvent.KEYCODE_DPAD_LEFT, inTools = true))
        assertNull(tvTransport(KeyEvent.KEYCODE_DPAD_RIGHT, inTools = true))
        assertEquals(TvTransport.TRANSPORT, tvTransport(KeyEvent.KEYCODE_DPAD_DOWN, inTools = true))
    }

    @Test fun `dedicated media keys work from either row and system navigation stays available`() {
        for (toolbar in listOf(false, true)) {
            assertEquals(TvTransport.INFO, tvTransport(KeyEvent.KEYCODE_INFO, toolbar))
            assertEquals(TvTransport.GUIDE, tvTransport(KeyEvent.KEYCODE_GUIDE, toolbar))
            assertEquals(TvTransport.TOGGLE, tvTransport(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, toolbar))
            assertEquals(TvTransport.PLAY, tvTransport(KeyEvent.KEYCODE_MEDIA_PLAY, toolbar))
            assertEquals(TvTransport.PAUSE, tvTransport(KeyEvent.KEYCODE_MEDIA_PAUSE, toolbar))
            assertEquals(TvTransport.BACKWARD, tvTransport(KeyEvent.KEYCODE_MEDIA_REWIND, toolbar))
            assertEquals(TvTransport.FORWARD, tvTransport(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, toolbar))
            assertNull(tvTransport(KeyEvent.KEYCODE_BACK, toolbar))
            assertNull(tvTransport(KeyEvent.KEYCODE_VOLUME_UP, toolbar))
        }
    }

    @Test fun `seeks use ten seconds and stay inside the known timeline`() {
        assertEquals(0L, skipPosition(2_000, 30_000, forward = false))
        assertEquals(2_000L, skipPosition(12_000, 30_000, forward = false))
        assertEquals(22_000L, skipPosition(12_000, 30_000, forward = true))
        assertEquals(30_000L, skipPosition(29_000, 30_000, forward = true))
        assertEquals(39_000L, skipPosition(29_000, -1, forward = true))
    }
}
