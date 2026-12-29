package io.github.antocanza.iptvreceiver.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.antocanza.iptvreceiver.data.ParentalCatalogRepository
import io.github.antocanza.iptvreceiver.model.*
import io.github.antocanza.iptvreceiver.playback.PlaybackRecoveryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal data class LiveSelection(val channel: CatalogItem, val playback: PlaybackViewModel)
internal data class LiveBrowserState(val selection: LiveSelection? = null, val expanded: Boolean = false,
    val error: FailureReason? = null)

/** The browser owns one retained player across category changes, expansion and rotation. */
internal class LiveBrowserViewModel(
    private val repository: CatalogRepository,
    private val session: Session,
    private val createPlayer: (CatalogItem, PlaybackSource) -> PlaybackViewModel,
) : ViewModel() {
    private val players = ViewModelStore()
    private val mutable = MutableStateFlow(LiveBrowserState())
    val state = mutable.asStateFlow()

    init {
        if (repository is ParentalCatalogRepository) viewModelScope.launch {
            repository.policy.drop(1).collect { stop() }
        }
    }

    fun tune(channel: CatalogItem) {
        if (channel.type != ContentType.LIVE) return
        val current = mutable.value.selection
        try {
            // Validate even a second press before expanding. A rejected selection leaves the old preview intact.
            val source = repository.stream(session.connection, channel, session.account.preferredLiveFormat)
            if (current?.channel?.id == channel.id) {
                if (current.playback.player.playerError != null ||
                    current.playback.recoveryState.value == PlaybackRecoveryState.FAILED) {
                    current.playback.retry()
                } else {
                    if (!current.playback.player.playWhenReady) current.playback.player.play()
                    expand(true)
                }
                return
            }
            players.clear()
            val player = ViewModelProvider.create(players, viewModelFactory {
                initializer { createPlayer(channel, source) }
            })[PlaybackViewModel::class]
            mutable.value = LiveBrowserState(LiveSelection(channel, player))
        } catch (error: ProviderException) {
            mutable.value = mutable.value.copy(error = error.reason)
        }
    }

    fun expand(enabled: Boolean) {
        mutable.value = mutable.value.copy(expanded = enabled && mutable.value.selection != null, error = null)
    }

    fun stop() {
        mutable.value = LiveBrowserState()
        players.clear()
    }

    override fun onCleared() = stop()
}

/** Debounce D-pad moves. Collecting only while visible cancels both the request and its refresh timer. */
internal class PreviewGuideViewModel(
    private val repository: CatalogRepository,
    private val connection: ProviderConnection,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) : ViewModel() {
    fun schedule(channel: CatalogItem) = flow {
        delay(350)
        while (true) {
            val programmes = try {
                repository.guide(connection, channel)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                emit(GuideState(busy = false, channel = channel, error = safeMessage(error)))
                return@flow
            }
            val refreshAt = now() + 300
            while (true) {
                val time = now()
                val remaining = programmes.asSequence().filter { it.endsAtSeconds > time }.take(4).toList()
                emit(GuideState(busy = false, channel = channel, programmes = remaining, asOfSeconds = time))
                val change = remaining.flatMap { listOf(it.startsAtSeconds, it.endsAtSeconds) }
                    .filter { it > time }.minOrNull() ?: refreshAt
                delay((minOf(refreshAt, change) - time).coerceIn(1, 300) * 1000)
                if (now() >= refreshAt || remaining.size < 4) break
            }
        }
    }
}
