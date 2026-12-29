package io.github.antocanza.iptvreceiver.ui

import io.github.antocanza.iptvreceiver.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuideViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val connection = ProviderConnection("Fixture", "https://example.test", "demo", "synthetic")
    private val historic = CatalogItem("1", "Channel", ContentType.LIVE)
    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun `guide preview skips passing focus and advances the current show without a new request`() = runTest(dispatcher) {
        val requests = mutableListOf<String>()
        val repository = object : CatalogRepository by FakeRepository() {
            override suspend fun guide(connection: ProviderConnection, item: CatalogItem): List<Programme> {
                requests += item.id
                return (0L..6L).map { Programme(it.toString(), "Show $it", "", it * 60, (it + 1) * 60, false, null) }
            }
        }
        val model = PreviewGuideViewModel(repository, connection) { 110 + currentTime / 1000 }
        val states = mutableListOf<GuideState>()
        val passing = backgroundScope.launch { model.schedule(historic).collect { states += it } }
        advanceTimeBy(300)
        passing.cancel()
        val active = backgroundScope.launch { model.schedule(historic.copy(id = "2")).collect { states += it } }
        advanceTimeBy(349)
        assertTrue(requests.isEmpty())
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf("1", "2", "3", "4"), states.single().programmes.map { it.id })
        advanceTimeBy(10_000); runCurrent()
        assertEquals("2", states.last().programmes.first().id)
        assertEquals(120L, states.last().asOfSeconds)
        active.cancel()
        advanceTimeBy(600_000)
        assertEquals(listOf("2"), requests)
    }

    @Test fun `guide refresh enriches historical channel capabilities and removes stale schedules after errors`() = runTest(dispatcher) {
        val current = historic.copy(catchupDays = 7)
        var fail = false
        val repository = object : CatalogRepository by FakeRepository() {
            override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?) = listOf(current)
            override suspend fun guide(connection: ProviderConnection, item: CatalogItem): List<Programme> {
                assertEquals(7, item.catchupDays)
                if (fail) throw ProviderException(FailureReason.UNAVAILABLE)
                return listOf(Programme("p", "Fixture", "", 1, 2, false, null))
            }
        }
        val model = GuideViewModel(repository, connection, historic)
        advanceUntilIdle()
        assertEquals(current, model.state.value.channel)
        assertEquals(1, model.state.value.programmes.size)
        fail = true
        model.load()
        advanceUntilIdle()
        assertEquals(FailureReason.UNAVAILABLE, model.state.value.error)
        assertTrue(model.state.value.programmes.isEmpty())
    }

    @Test fun `retry cancels old guide work and removed channels never receive a guide request`() = runTest(dispatcher) {
        var calls = 0
        var cancellations = 0
        var removed = false
        val repository = object : CatalogRepository by FakeRepository() {
            override suspend fun items(connection: ProviderConnection, type: ContentType, categoryId: String?) = if (removed) emptyList() else listOf(historic)
            override suspend fun guide(connection: ProviderConnection, item: CatalogItem): List<Programme> {
                calls++
                try { awaitCancellation() } finally { cancellations++ }
            }
        }
        val model = GuideViewModel(repository, connection, historic)
        runCurrent()
        removed = true
        model.load()
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(1, cancellations)
        assertEquals(FailureReason.UNAVAILABLE, model.state.value.error)
    }
}
