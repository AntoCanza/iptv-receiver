package io.github.antocanza.iptvreceiver

import android.content.res.Configuration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvModeTest {
    @Test fun televisionIsIndependentOfNightMode() {
        assertTrue(isTelevision(Configuration.UI_MODE_TYPE_TELEVISION or Configuration.UI_MODE_NIGHT_YES))
        assertTrue(isTelevision(Configuration.UI_MODE_TYPE_TELEVISION or Configuration.UI_MODE_NIGHT_NO))
        assertFalse(isTelevision(Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_YES))
        assertFalse(isTelevision(Configuration.UI_MODE_TYPE_UNDEFINED))
        assertFalse(isTelevision(Configuration.UI_MODE_TYPE_DESK))
    }
}
