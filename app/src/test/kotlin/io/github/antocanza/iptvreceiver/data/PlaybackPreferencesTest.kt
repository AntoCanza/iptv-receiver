package io.github.antocanza.iptvreceiver.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackPreferencesTest {
    private val saved = mutableMapOf<String, Boolean>()

    private fun load() = PlaybackPreferences(
        readBoolean = { key, default -> saved[key] ?: default },
        writeBoolean = { key, value -> saved[key] = value }
    )

    @Test fun `autoplay can be disabled persistently without changing audio leveling`() {
        val initial = load()
        assertTrue(initial.autoplayNext.value)
        initial.setAutoplayNext(false)
        assertFalse(initial.autoplayNext.value)
        assertFalse(load().autoplayNext.value)
        assertTrue(load().volumeLevelingEnabled.value)
    }

    @Test fun `volume leveling defaults to on for new installs and upgrades without writing defaults`() {
        assertTrue(load().volumeLevelingEnabled.value)
        assertTrue(saved.isEmpty())
        saved["other_setting"] = false
        assertTrue(load().volumeLevelingEnabled.value)
        assertEquals(mapOf("other_setting" to false), saved)
    }

    @Test fun `turning leveling off and back on updates observers and survives reloads`() {
        val first = load()
        val observed = first.volumeLevelingEnabled
        first.setVolumeLevelingEnabled(false)
        assertFalse(observed.value)
        assertEquals(mapOf("volume_leveling" to false), saved)

        val reopened = load()
        assertFalse(reopened.volumeLevelingEnabled.value)
        reopened.setVolumeLevelingEnabled(true)
        assertTrue(reopened.volumeLevelingEnabled.value)
        assertTrue(load().volumeLevelingEnabled.value)
    }
}
