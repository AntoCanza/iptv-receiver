package io.github.antocanza.iptvreceiver.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TrackPreferencesTest {
    private val saved = mutableMapOf<String, String>()

    private fun store(account: String = "user-a", series: String? = null) =
        TrackPreferences(account, series, saved::get) { key, value ->
            if (value == null) saved.remove(key) else saved[key] = value
        }

    @Test fun `each series and account has independent choices and auto restores account defaults`() {
        store().select(false, false, false, "it")
        store().select(true, true, true, null)
        val show = store(series = "private-show-name")
        assertEquals("it", show.preference(false))
        assertEquals(SUBTITLES_OFF, show.preference(true))
        show.select(false, false, false, "en_us")
        show.select(true, false, false, "fr")
        val nextEpisode = store(series = "private-show-name")
        assertEquals("en-US", nextEpisode.preference(false))
        assertEquals("fr", nextEpisode.preference(true))
        assertEquals("it", store(series = "other").preference(false))
        assertEquals(SUBTITLES_OFF, store().preference(true))
        assertNull(store("user-b", "private-show-name").preference(true))
        nextEpisode.select(true, false, true, null)
        assertEquals(SUBTITLES_OFF, nextEpisode.preference(true))
        assertFalse(saved.toString().contains("private-show-name"))
    }

    @Test fun `off is remembered per series even without a text language and does not change audio`() {
        store().select(true, false, false, "de")
        val show = store(series = "show")
        show.select(false, false, false, "es")
        show.select(true, true, false, null)
        assertEquals(SUBTITLES_OFF, show.preference(true))
        assertEquals("es", show.preference(false))
        assertEquals("de", store().preference(true))
    }

    @Test fun `unlabelled or invalid track choices cannot overwrite a usable language or persist provider text`() {
        val settings = store()
        settings.select(false, false, false, "it")
        for (invalid in listOf(null, "und", "zxx", "Unknown (1)", "https://example.test/a")) {
            assertNull(trackLanguage(invalid))
            settings.select(false, false, false, invalid)
            assertEquals("it", settings.preference(false))
        }
        settings.select(false, false, true, null)
        assertNull(settings.preference(false))
    }
}
