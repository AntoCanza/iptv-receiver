package io.github.antocanza.iptvreceiver.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import io.github.antocanza.iptvreceiver.R
import io.github.antocanza.iptvreceiver.data.DownloadEntry
import io.github.antocanza.iptvreceiver.data.DownloadStatus
import io.github.antocanza.iptvreceiver.data.ParentalPolicy
import io.github.antocanza.iptvreceiver.data.WatchTarget
import io.github.antocanza.iptvreceiver.model.ContentType
import io.github.antocanza.iptvreceiver.model.Episode
import kotlinx.coroutines.delay

/** Follow the episode actually played, never a global resume suggestion or an earlier gap. */
internal fun followingEpisode(target: WatchTarget, episodes: List<Episode>): WatchTarget? {
    val current = target.episode ?: return null
    if (target.item.type != ContentType.SERIES || current.season <= 0 || current.number <= 0) return null
    val next = episodes.asSequence().filter {
        it.id != current.id && it.number > 0 && (it.season > current.season ||
            (it.season == current.season && it.number > current.number))
    }.minWithOrNull(compareBy<Episode> { it.season }.thenBy { it.number }) ?: return null
    return WatchTarget(target.item, next)
}

private const val COUNTDOWN = 10

/** Downloads may be incomplete. Never skip a missing episode or guess the season finale offline. */
internal fun followingDownload(current: DownloadEntry, entries: List<DownloadEntry>,
    account: String?, policy: ParentalPolicy): DownloadEntry? {
    val episode = current.target.episode ?: return null
    if (episode.season <= 0 || episode.number <= 0 || account != current.account) return null
    return entries.firstOrNull {
        val candidate = it.target.episode
        it.account == account && it.status == DownloadStatus.READY && it.target.item.type == ContentType.SERIES &&
            it.target.item.id == current.target.item.id && candidate?.season == episode.season &&
            candidate.number == episode.number + 1 && it.allowed(policy)
    }
}

@Composable
internal fun NextEpisodePrompt(player: Player, next: WatchTarget, autoplay: Boolean,
    busy: Boolean, play: () -> Unit, leave: () -> Unit, offline: Boolean = false) {
    val episode = next.episode ?: return
    var ended by remember(player) { mutableStateOf(player.playbackState == Player.STATE_ENDED) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                ended = playbackState == Player.STATE_ENDED
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    if (!ended) return
    val owner = LocalLifecycleOwner.current
    val start by rememberUpdatedState(play)
    var seconds by remember(player) { mutableIntStateOf(COUNTDOWN) }
    // Never use the watched threshold (95%) to interrupt a playing episode.
    // Leaving the foreground suspends the timer, even when the Activity stays alive.
    LaunchedEffect(owner, player, autoplay, busy) {
        if (autoplay && !busy) owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (seconds > 0) {
                delay(1_000)
                seconds--
                if (seconds == 0 && player.playbackState == Player.STATE_ENDED) start()
            }
        }
    }
    AlertDialog(
        onDismissRequest = leave,
        title = { Text(stringResource(R.string.next_episode)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(next.item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.season_number, episode.season) + " · " +
                    stringResource(R.string.episode_number, episode.number, episode.title),
                    style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (autoplay) {
                    Text(stringResource(R.string.autoplay_in, seconds))
                    LinearProgressIndicator(progress = { seconds.toFloat() / COUNTDOWN }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(onClick = play, enabled = !busy, modifier = Modifier.tvFocus().tvInitialFocus()) {
                Text(stringResource(R.string.play))
            }
        },
        dismissButton = {
            TextButton(onClick = leave, modifier = Modifier.tvFocus()) {
                Text(stringResource(if (offline) R.string.downloads else R.string.details_episodes))
            }
        })
}
