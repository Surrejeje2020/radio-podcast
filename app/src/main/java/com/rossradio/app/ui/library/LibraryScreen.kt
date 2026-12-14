package com.rossradio.app.ui.library

import android.net.Uri
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.data.radio.Station
import com.rossradio.app.playback.Media
import com.rossradio.app.ui.components.MediaRow
import com.rossradio.app.ui.components.SectionTitle
import com.rossradio.app.ui.player.Artwork
import com.rossradio.app.ui.podcast.EpisodeRow
import com.rossradio.app.ui.podcast.PodcastViewModel
import com.rossradio.app.ui.radio.Message
import com.rossradio.app.ui.radio.RadioViewModel
import com.rossradio.app.ui.radio.StationRow

/** Your collections: podcasts you follow, favourite stations and listening history. */
@Composable
fun LibraryScreen(
    radioViewModel: RadioViewModel,
    podcastViewModel: PodcastViewModel,
    currentMediaId: String?,
    onPlayStation: (Station) -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onOpenPodcast: (feedUrl: String) -> Unit,
) {
    val subscriptions by podcastViewModel.subscriptions.collectAsStateWithLifecycle()
    val played by podcastViewModel.played.collectAsStateWithLifecycle()
    val downloads by podcastViewModel.downloads.collectAsStateWithLifecycle()
    val downloadsBytes by podcastViewModel.downloadsBytes.collectAsStateWithLifecycle()
    var confirmDeleteAll by remember { mutableStateOf(false) }
    val favorites by radioViewModel.favorites.collectAsStateWithLifecycle()
    val recent by radioViewModel.recent.collectAsStateWithLifecycle()
    val favoriteIds by radioViewModel.favoriteIds.collectAsStateWithLifecycle()

    if (subscriptions.isEmpty() && favorites.isEmpty() && recent.isEmpty() && played.isEmpty() && downloads.isEmpty()) {
        Message("Follow a podcast or tap ☆ on a station: your collections will show up here.")
        return
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text("Delete all downloads?") },
            text = { Text("Downloaded episodes are removed from the phone. They can still be streamed.") },
            confirmButton = {
                TextButton(onClick = { confirmDeleteAll = false; podcastViewModel.removeAllDownloads() }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text("Cancel") } },
        )
    }

    val header = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp)
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        if (downloads.isNotEmpty()) {
            item {
                SectionTitle(
                    "Downloads · ${formatSize(downloadsBytes)}",
                    modifier = header,
                    action = "Delete all",
                    onAction = { confirmDeleteAll = true },
                )
            }
            items(downloads, key = { "dl-" + it.id }) { episode ->
                EpisodeRow(
                    episode = episode,
                    isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                    showPodcast = true,
                    onPlay = { onPlayEpisode(episode) },
                    onToggleCompleted = { podcastViewModel.setCompleted(episode.id, !episode.completed) },
                    onDownload = { podcastViewModel.download(episode.id) },
                    onRemoveDownload = { podcastViewModel.removeDownload(episode.id) },
                )
            }
        }

        item { SectionTitle("Podcasts you follow", modifier = header) }
        if (subscriptions.isEmpty()) {
            item { Hint("Open a podcast and tap Follow.") }
        }
        items(subscriptions, key = { "sub-" + it.feedUrl }) { p ->
            MediaRow(
                artwork = { Artwork(p.artworkUrl?.let(Uri::parse), isLive = false, modifier = Modifier.fillMaxSize(), key = p.title) },
                title = p.title,
                subtitle = p.author,
                onClick = { onOpenPodcast(p.feedUrl) },
            )
        }

        item { SectionTitle("Favourite stations", modifier = header) }
        if (favorites.isEmpty()) {
            item { Hint("Tap ☆ on a station to keep it here.") }
        }
        items(favorites, key = { "fav-" + it.uuid }) { station ->
            StationRow(
                station = station,
                isFavorite = true,
                isCurrent = currentMediaId == Media.RADIO_PREFIX + station.uuid,
                onPlay = { onPlayStation(station) },
                onToggleFavorite = { radioViewModel.toggleFavorite(station) },
            )
        }

        if (recent.isNotEmpty()) {
            item { SectionTitle("Recently played stations", modifier = header, action = "Clear", onAction = radioViewModel::clearHistory) }
            items(recent, key = { "recent-" + it.uuid }) { station ->
                StationRow(
                    station = station,
                    isFavorite = station.uuid in favoriteIds,
                    isCurrent = currentMediaId == Media.RADIO_PREFIX + station.uuid,
                    onPlay = { onPlayStation(station) },
                    onToggleFavorite = { radioViewModel.toggleFavorite(station) },
                )
            }
        }

        if (played.isNotEmpty()) {
            item { SectionTitle("Played episodes", modifier = header) }
            items(played, key = { "played-" + it.id }) { episode ->
                EpisodeRow(
                    episode = episode,
                    isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                    showPodcast = true,
                    onPlay = { onPlayEpisode(episode) },
                    onToggleCompleted = { podcastViewModel.setCompleted(episode.id, !episode.completed) },
                    onDownload = { podcastViewModel.download(episode.id) },
                    onRemoveDownload = { podcastViewModel.removeDownload(episode.id) },
                )
            }
        }
    }
}

/** "245 MB", "1.2 GB". */
private fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
    else -> "${(bytes / 1_000_000).coerceAtLeast(if (bytes > 0) 1 else 0)} MB"
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
