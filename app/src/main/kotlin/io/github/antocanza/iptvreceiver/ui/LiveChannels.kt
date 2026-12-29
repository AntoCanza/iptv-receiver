package io.github.antocanza.iptvreceiver.ui

import android.view.KeyEvent
import io.github.antocanza.iptvreceiver.model.CatalogItem
import io.github.antocanza.iptvreceiver.model.CatalogRepository
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Programme
import io.github.antocanza.iptvreceiver.model.ProviderConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class ChannelAction { List, Up, Down, Last }

internal fun channelKey(code: Int, hasGuide: Boolean = false): ChannelAction? = when (code) {
    KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> ChannelAction.Up
    KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> ChannelAction.Down
    KeyEvent.KEYCODE_LAST_CHANNEL -> ChannelAction.Last
    KeyEvent.KEYCODE_GUIDE -> if (hasGuide) null else ChannelAction.List
    KeyEvent.KEYCODE_TV_CONTENTS_MENU -> ChannelAction.List
    else -> null
}

internal fun liveRows(items: List<CatalogItem>): List<CatalogItem> = items.asSequence()
    .filter { it.type == ContentType.LIVE && it.id.isNotBlank() }.distinctBy { it.id }.toList()

/** Navigation must not expand a filtered result, even when the previous channel has disappeared. */
internal fun channelDestination(rows: List<CatalogItem>, playing: String, previous: String?, action: ChannelAction): CatalogItem? {
    if (action == ChannelAction.List || rows.isEmpty()) return null
    if (action == ChannelAction.Last) return rows.firstOrNull { it.id == previous && it.id != playing }
    val index = rows.indexOfFirst { it.id == playing }
    val next = when {
        action == ChannelAction.Up -> (index + 1) % rows.size
        index <= 0 -> rows.lastIndex
        else -> index - 1
    }
    return rows[next].takeUnless { it.id == playing }
}

internal data class NowNext(val current: Programme? = null, val next: Programme? = null)

internal fun nowAndNext(entries: List<Programme>, now: Long): NowNext {
    val upcoming = entries.filter {
        // Ignore missing times and sentinels before formatting provider dates on the device.
        it.startsAtSeconds in 0L..253_402_300_799L && it.endsAtSeconds > now && it.startsAtSeconds < it.endsAtSeconds
    }
    val current = unambiguousCurrentProgramme(upcoming, now)
    val next = upcoming.asSequence().filter { it.startsAtSeconds > now && it.startsAtSeconds >= (current?.endsAtSeconds ?: now) }
        .minByOrNull { it.startsAtSeconds }
    return NowNext(current, next)
}

internal data class ChannelPanel(
    val rows: List<CatalogItem> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val highlighted: CatalogItem? = null,
    val schedule: NowNext? = null,
)

/** One browser belongs to one player. Its only source is the same policy-filtered repository as the catalog. */
internal class LiveChannels(
    private val scope: CoroutineScope,
    private val repository: CatalogRepository,
    private val connection: ProviderConnection,
    val playing: CatalogItem,
    channels: List<CatalogItem>,
    private val previous: CatalogItem?,
    private val seconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val mutablePanel = MutableStateFlow<ChannelPanel?>(null)
    val panel = mutablePanel.asStateFlow()
    private var rows = channels.takeIf { it.isNotEmpty() }?.let(::liveRows)
    private var loading: Job? = null
    private var preview: Job? = null
    private data class CachedSchedule(val expiresAt: Long, val schedule: NowNext)
    private val schedules = linkedMapOf<String, CachedSchedule>()

    fun destination(action: ChannelAction) = channelDestination(rows.orEmpty(), playing.id, previous?.id, action)

    fun replaceRows(channels: List<CatalogItem>) {
        dismiss()
        rows = liveRows(channels)
    }

    fun dismiss(): Boolean {
        loading?.cancel()
        preview?.cancel()
        val open = mutablePanel.value != null
        mutablePanel.value = null
        return open
    }

    fun command(action: ChannelAction, loaded: (List<CatalogItem>) -> Unit, switch: (CatalogItem) -> Unit) {
        if (action == ChannelAction.List && mutablePanel.value?.failed == false) {
            dismiss()
            return
        }
        if (rows != null) {
            applyAction(action, switch)
            return
        }
        if (loading?.isActive == true) return
        mutablePanel.value = ChannelPanel(loading = true)
        loading = scope.launch {
            val result = try {
                liveRows(repository.items(connection, ContentType.LIVE, playing.categoryId))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ensureActive()
                mutablePanel.value = ChannelPanel(failed = true)
                return@launch
            }
            ensureActive()
            loading = null
            rows = result
            loaded(result)
            applyAction(action, switch)
        }
    }

    private fun applyAction(action: ChannelAction, switch: (CatalogItem) -> Unit) {
        val destination = destination(action)
        if (destination != null) {
            dismiss()
            switch(destination)
        } else {
            val items = rows.orEmpty()
            mutablePanel.value = ChannelPanel(rows = items)
            val current = items.firstOrNull { it.id == playing.id } ?: items.firstOrNull()
            if (current != null) highlight(current)
        }
    }

    fun highlight(channel: CatalogItem) {
        val panel = mutablePanel.value ?: return
        if (panel.highlighted?.id == channel.id) return
        preview?.cancel()
        mutablePanel.value = panel.copy(highlighted = channel, schedule = null)
        preview = scope.launch {
            // Debounce key repeats and request a single guide for the highlighted row, never the whole list.
            delay(350)
            while (isActive) {
                val cached = schedules[channel.id]?.takeIf { it.expiresAt - seconds() in 1L..60L } ?: run {
                    val result = try {
                        nowAndNext(repository.guide(connection, channel), seconds())
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) { NowNext() }
                    ensureActive()
                    if (schedules.size >= 8) schedules.remove(schedules.keys.first())
                    // The preview and the in-player list must agree when a show changes during this minute.
                    val expiresAt = minOf(seconds() + 60L, result.current?.endsAtSeconds ?: Long.MAX_VALUE,
                        result.next?.startsAtSeconds ?: Long.MAX_VALUE)
                    CachedSchedule(expiresAt, result).also { schedules[channel.id] = it }
                }
                mutablePanel.value = mutablePanel.value?.copy(schedule = cached.schedule)
                delay((cached.expiresAt - seconds()).coerceIn(1L, 60L) * 1_000L)
            }
        }
    }
}
