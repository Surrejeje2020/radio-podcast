package com.rossradio.app.ui.home

import com.rossradio.app.ui.player.LocalEpisodeQueue
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.data.radio.Station
import com.rossradio.app.playback.Media
import com.rossradio.app.ui.components.LiveBadge
import com.rossradio.app.ui.components.MediaRow
import com.rossradio.app.ui.components.PillToggle
import com.rossradio.app.ui.radio.LocalStationCoverEditor
import com.rossradio.app.ui.radio.stationArtwork
import com.rossradio.app.ui.components.ProgressLine
import com.rossradio.app.ui.components.SectionTitle
import com.rossradio.app.ui.components.UbuntuCard
import com.rossradio.app.ui.player.Artwork
import com.rossradio.app.ui.podcast.PodcastViewModel
import com.rossradio.app.ui.podcast.formatDate
import com.rossradio.app.ui.podcast.formatMinutes
import com.rossradio.app.ui.radio.RadioViewModel
import com.rossradio.app.ui.theme.ubuntu

enum class HomeMode(val label: String) { Podcasts("Podcasts"), Radio("Live radio") }

@Composable
fun HomeScreen(
    mode: HomeMode,
    onModeChange: (HomeMode) -> Unit,
    radioViewModel: RadioViewModel,
    podcastViewModel: PodcastViewModel,
    currentMediaId: String?,
    onPlayStation: (Station) -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onOpenPodcast: (feedUrl: String) -> Unit,
    onGoToPodcasts: () -> Unit,
    onGoToRadio: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            PillToggle(
                options = HomeMode.entries.map { it.label },
                selected = mode.ordinal,
                onSelect = { onModeChange(HomeMode.entries[it]) },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            )
        }
        when (mode) {
            HomeMode.Podcasts -> podcastSections(
                podcastViewModel, currentMediaId, onPlayEpisode, onOpenPodcast, onGoToPodcasts,
            )
            HomeMode.Radio -> radioSections(radioViewModel, currentMediaId, onPlayStation, onGoToRadio)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.podcastSections(
    vm: PodcastViewModel,
    currentMediaId: String?,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onOpenPodcast: (String) -> Unit,
    onGoToPodcasts: () -> Unit,
) {
    item {
        val inProgress by vm.inProgress.collectAsStateWithLifecycle()
        val latest by vm.latest.collectAsStateWithLifecycle()
        val subscriptions by vm.subscriptions.collectAsStateWithLifecycle()

        Column {
            if (inProgress.isNotEmpty()) {
                SectionTitle("Continue listening", modifier = Modifier.padding(horizontal = 16.dp))
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    inProgress.take(3).forEach { episode ->
                        ContinueCard(
                            episode = episode,
                            isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                            onClick = { onPlayEpisode(episode) },
                        )
                    }
                }
            }
            if (latest.isNotEmpty()) {
                SectionTitle(
                    "New episodes",
                    modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp),
                    action = "Podcasts",
                    onAction = onGoToPodcasts,
                )
                latest.take(20).forEach { episode ->
                    NewEpisodeRow(
                        episode = episode,
                        isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                        onPlay = { onPlayEpisode(episode) },
                        onToggleCompleted = { vm.setCompleted(episode.id, !episode.completed) },
                        onOpenPodcast = { onOpenPodcast(episode.feedUrl) },
                        onDownload = { vm.download(episode.id) },
                        onRemoveDownload = { vm.removeDownload(episode.id) },
                    )
                }
            }
            if (inProgress.isEmpty() && latest.isEmpty()) {
                EmptyHome(
                    text = if (subscriptions.isEmpty()) {
                        "Follow a few podcasts and their new episodes will show up here."
                    } else {
                        "No episodes yet. Pull new ones from the Podcasts tab."
                    },
                    action = "Find podcasts",
                    onAction = onGoToPodcasts,
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.radioSections(
    vm: RadioViewModel,
    currentMediaId: String?,
    onPlayStation: (Station) -> Unit,
    onGoToRadio: () -> Unit,
) {
    item {
        val favorites by vm.favorites.collectAsStateWithLifecycle()
        val recent by vm.recent.collectAsStateWithLifecycle()
        val top by vm.topItaly.collectAsStateWithLifecycle()
        val favoriteIds by vm.favoriteIds.collectAsStateWithLifecycle()

        Column {
            // "On air now": your favourites first, else what Italy listens to.
            val onAir = favorites.ifEmpty { top.take(10) }
            if (onAir.isNotEmpty()) {
                SectionTitle(
                    if (favorites.isNotEmpty()) "Your stations" else "On air now",
                    modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                    action = "See all",
                    onAction = onGoToRadio,
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(onAir, key = { it.uuid }) { station ->
                        StationCard(
                            station = station,
                            isCurrent = currentMediaId == Media.RADIO_PREFIX + station.uuid,
                            onClick = { onPlayStation(station) },
                        )
                    }
                }
            }
            if (recent.isNotEmpty()) {
                SectionTitle("Recently played", modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
                recent.take(5).forEach { station ->
                    HomeStationRow(station, station.uuid in favoriteIds, currentMediaId, onPlayStation) { vm.toggleFavorite(station) }
                }
            }
            if (favorites.isNotEmpty() && top.isNotEmpty()) {
                SectionTitle("Popular in Italy", modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
                top.take(10).forEach { station ->
                    HomeStationRow(station, station.uuid in favoriteIds, currentMediaId, onPlayStation) { vm.toggleFavorite(station) }
                }
            }
            if (onAir.isEmpty() && recent.isEmpty()) {
                EmptyHome(
                    text = "Couldn't load stations right now.",
                    action = "Try again",
                    onAction = vm::loadTopItaly,
                )
            }
        }
    }
}

@Composable
private fun ContinueCard(episode: EpisodeWithPodcast, isCurrent: Boolean, onClick: () -> Unit) {
    UbuntuCard(modifier = Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                (episode.artworkUrl ?: episode.podcastArtworkUrl)?.let(Uri::parse),
                isLive = false,
                modifier = Modifier.size(72.dp),
                corner = 12.dp,
                key = episode.podcastTitle,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    episode.podcastTitle.uppercase(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    color = MaterialTheme.ubuntu.accentText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    episode.title,
                    style = MaterialTheme.typography.titleMedium,
                    lineHeight = 20.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isCurrent) MaterialTheme.ubuntu.accentText else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 2.dp),
                )
                val left = (episode.durationMs - episode.positionMs).takeIf { episode.durationMs > 0 }
                Text(
                    listOfNotNull(formatDate(episode.publishedAt), left?.let { formatMinutes(it) + " left" }).joinToString(" · "),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (episode.durationMs > 0) {
                    ProgressLine(
                        episode.positionMs.toFloat() / episode.durationMs,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NewEpisodeRow(
    episode: EpisodeWithPodcast,
    isCurrent: Boolean,
    onPlay: () -> Unit,
    onToggleCompleted: () -> Unit,
    onOpenPodcast: () -> Unit,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val queue = LocalEpisodeQueue.current
    MediaRow(
        artwork = {
            Artwork(
                (episode.artworkUrl ?: episode.podcastArtworkUrl)?.let(Uri::parse),
                isLive = false,
                modifier = Modifier.fillMaxSize(),
                key = episode.podcastTitle,
            )
        },
        title = episode.podcastTitle,
        subtitle = listOfNotNull(
            "⬇".takeIf { episode.isDownloaded },
            formatDate(episode.publishedAt),
            episode.title,
        ).joinToString(" · "),
        onClick = onPlay,
        highlighted = isCurrent,
        trailingText = when {
            episode.isDownloading -> "Saving…"
            episode.completed -> "Played"
            episode.durationMs > 0 -> formatMinutes(episode.durationMs)
            else -> null
        },
    ) {
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More options", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Play next") }, onClick = { menu = false; queue.playNext(episode) })
                DropdownMenuItem(text = { Text("Add to queue") }, onClick = { menu = false; queue.addToQueue(episode) })
                DropdownMenuItem(
                    text = { Text(if (episode.completed) "Mark as unplayed" else "Mark as played") },
                    onClick = { menu = false; onToggleCompleted() },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            when {
                                episode.isDownloaded -> "Remove download"
                                episode.isDownloading -> "Cancel download"
                                else -> "Download"
                            },
                        )
                    },
                    onClick = {
                        menu = false
                        if (episode.isDownloaded || episode.isDownloading) onRemoveDownload() else onDownload()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Go to podcast") },
                    onClick = { menu = false; onOpenPodcast() },
                )
            }
        }
    }
}

@Composable
private fun StationCard(station: Station, isCurrent: Boolean, onClick: () -> Unit) {
    val editCover = LocalStationCoverEditor.current
    UbuntuCard(modifier = Modifier.width(132.dp), onClick = onClick, onLongClick = { editCover(station.uuid, station.name) }) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                Artwork(
                    stationArtwork(station),
                    isLive = true,
                    modifier = Modifier.size(112.dp),
                    key = station.name,
                )
                LiveBadge(modifier = Modifier.padding(6.dp))
            }
            Column {
                Text(
                    station.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isCurrent) MaterialTheme.ubuntu.accentText else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    listOf(station.tags.firstOrNull().orEmpty(), station.countryCode).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeStationRow(
    station: Station,
    isFavorite: Boolean,
    currentMediaId: String?,
    onPlay: (Station) -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val editCover = LocalStationCoverEditor.current
    MediaRow(
        artwork = { Artwork(stationArtwork(station), isLive = true, modifier = Modifier.fillMaxSize(), key = station.name) },
        title = station.name,
        subtitle = listOf(station.tags.take(2).joinToString(", "), station.country).filter { it.isNotBlank() }.joinToString(" · "),
        onClick = { onPlay(station) },
        onLongClick = { editCover(station.uuid, station.name) },
        highlighted = currentMediaId == Media.RADIO_PREFIX + station.uuid,
    ) {
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = if (isFavorite) "Remove from favourites" else "Add to favourites",
                tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyHome(text: String, action: String, onAction: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onAction, modifier = Modifier.padding(top = 16.dp)) { Text(action) }
    }
}
