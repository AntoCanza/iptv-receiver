package io.github.antocanza.iptvreceiver.ui

import android.view.KeyEvent
import io.github.antocanza.iptvreceiver.data.ParentalCatalogRepository
import io.github.antocanza.iptvreceiver.data.ParentalControls
import io.github.antocanza.iptvreceiver.data.categoryKey
import io.github.antocanza.iptvreceiver.model.Account
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.PlaybackSource
import io.github.antocanza.iptvreceiver.model.Programme
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LiveChannelsTest {
    @get:Rule val folder = TemporaryFolder()
    private val connection = ProviderConnection("Demo", "https://example.test", "viewer", "demo")
    private val channel = CatalogItem("11", "First", ContentType.LIVE, categoryId = "favorites")
    private val second = channel.copy(id = "22", title = "Second")
    private val third = channel.copy(id = "33", title = "Third")
    private fun show(start: Long, end: Long) = Programme("$start", "Show", "", start, end, false, null)

    @Test fun `preview and TS recovery resolve only qualities currently allowed for the channel`() = runTest {
        val session = Session(connection, Account("Active", null, listOf("m3u8", "ts")))
        val main = channel.copy(title = "News FHD", categoryId = "1", programmeIdentity = "news")
        val alternative = main.copy(id = "22", title = "News HD", categoryId = "2")
        val provider = object : CatalogRepository by FakeRepository() {
            override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?) =
                listOf(main, alternative)
            override fun stream(connection: ProviderConnection, item: CatalogItem, liveFormat: String) =
                PlaybackSource("https://media.example.test/${item.id}.$liveFormat", "${item.id}.$liveFormat", true)
        }
        val controls = ParentalControls(folder.root.resolve("rules"))
        val repository = ParentalCatalogRepository(provider, controls)
        val selected = repository.items(connection, ContentType.LIVE, null).single()
        assertEquals(listOf("11.m3u8", "22.m3u8"), repository.liveSources(session, selected, "m3u8").map { it.title })
        controls.update(controls.create("parent-password"), category = categoryKey(connection, ContentType.LIVE, "2"), blocked = true)
        assertEquals(listOf("11.ts"), repository.liveSources(session, selected, "ts").map { it.title })
    }

    @Test fun `live remote shortcuts leave Back and transport keys to the normal player`() {
        assertEquals(ChannelAction.Up, channelKey(KeyEvent.KEYCODE_CHANNEL_UP))
        assertEquals(ChannelAction.Down, channelKey(KeyEvent.KEYCODE_CHANNEL_DOWN))
        assertEquals(ChannelAction.Last, channelKey(KeyEvent.KEYCODE_LAST_CHANNEL))
        assertEquals(ChannelAction.List, channelKey(KeyEvent.KEYCODE_GUIDE))
        assertNull(channelKey(KeyEvent.KEYCODE_GUIDE, hasGuide = true))
        assertEquals(ChannelAction.List, channelKey(KeyEvent.KEYCODE_TV_CONTENTS_MENU, hasGuide = true))
        assertNull(channelKey(KeyEvent.KEYCODE_BACK))
        assertNull(channelKey(KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test fun `zapping wraps only within the source order and previous cannot escape a filter`() {
        val rows = liveRows(listOf(second, channel.copy(type = ContentType.MOVIE), channel, third, second))
        assertEquals(listOf(second, channel, third), rows)
        assertEquals(second, channelDestination(rows, third.id, null, ChannelAction.Up))
        assertEquals(third, channelDestination(rows, second.id, null, ChannelAction.Down))
        assertEquals(second, channelDestination(rows, channel.id, second.id, ChannelAction.Last))
        assertNull(channelDestination(rows, channel.id, "removed", ChannelAction.Last))
        assertNull(channelDestination(listOf(channel), channel.id, null, ChannelAction.Up))
        assertNull(channelDestination(emptyList(), channel.id, null, ChannelAction.Down))
    }

    @Test fun `expanding a retained preview from favourites replaces the old channel order`() = runTest {
        val browser = LiveChannels(backgroundScope, FakeRepository(), connection, channel, listOf(channel, second, third), second)
        assertEquals(second, browser.destination(ChannelAction.Last))
        browser.command(ChannelAction.List, { error("Existing list") }, { error("Preview only") })
        browser.replaceRows(listOf(third, channel, third))
        assertNull(browser.panel.value)
        assertNull(browser.destination(ChannelAction.Last))
        assertEquals(third, browser.destination(ChannelAction.Up))
        browser.command(ChannelAction.List, { error("Existing list") }, { error("Preview only") })
        assertEquals(listOf(third, channel), browser.panel.value?.rows)
        browser.dismiss()
    }

    @Test fun `now and next use boundaries exclude invalid events and avoid ambiguous current labels`() {
        val current = show(20, 50)
        val next = show(50, 80)
        val guide = listOf(next, show(1, 20), show(85, 84), current, show(Long.MAX_VALUE - 1, Long.MAX_VALUE))
        assertEquals(NowNext(current, next), nowAndNext(guide, 20))
        assertEquals(NowNext(next), nowAndNext(guide, 50))
        assertEquals(NowNext(), nowAndNext(guide, 82))
        assertNull(nowAndNext(guide + show(15, 55), 30).current)
    }

    @Test fun `only the settled highlighted channel fetches a guide and Back cancels refresh`() = runTest {
        val requested = mutableListOf<String>()
        val repository = object : CatalogRepository by FakeRepository() {
            override suspend fun guide(connection: ProviderConnection, item: CatalogItem): List<Programme> {
                requested.add(item.id)
                return emptyList()
            }
        }
        val browser = LiveChannels(backgroundScope, repository, connection, channel, listOf(channel, second, third), null) { 20 }
        browser.command(ChannelAction.List, { error("Existing list") }, { error("Preview only") })
        browser.highlight(second)
        advanceTimeBy(200)
        browser.highlight(third)
        advanceTimeBy(380)
        assertEquals(listOf(third.id), requested)
        assertEquals(NowNext(), browser.panel.value?.schedule)
        browser.highlight(channel)
        browser.highlight(third)
        advanceTimeBy(400)
        assertEquals(1, requested.size)
        assertTrue(browser.dismiss())
        assertFalse(browser.dismiss())
        advanceTimeBy(65_000)
        assertNull(browser.panel.value)
        assertEquals(1, requested.size)
    }

    @Test fun `the open mini guide advances at the next programme even inside the cache window`() = runTest {
        val first = show(20, 25)
        val next = show(25, 50)
        val repository = object : CatalogRepository by FakeRepository() {
            override suspend fun guide(connection: ProviderConnection, item: CatalogItem) = listOf(first, next)
        }
        val browser = LiveChannels(backgroundScope, repository, connection, channel, listOf(channel), null) {
            20 + testScheduler.currentTime / 1000
        }
        browser.command(ChannelAction.List, { error("Existing list") }, { error("Preview only") })
        advanceTimeBy(500)
        assertEquals(NowNext(first, next), browser.panel.value?.schedule)
        advanceTimeBy(5_000)
        assertEquals(NowNext(next), browser.panel.value?.schedule)
        browser.dismiss()
    }

    @Test fun `Back during a category fetch prevents a late channel switch`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repository = FakeRepository().also { it.itemsGate = gate }
        val browser = LiveChannels(backgroundScope, repository, connection, channel, emptyList(), null)
        assertFalse(repository.itemsRequested)
        browser.command(ChannelAction.Up, { error("Unexpected list") }, { error("Unexpected channel") })
        runCurrent()
        assertEquals(listOf("favorites"), repository.requestedCategories)
        assertTrue(browser.dismiss())
        gate.complete(Unit)
        runCurrent()
        assertNull(browser.panel.value)
    }
}
