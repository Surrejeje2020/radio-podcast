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

/**
 * The "Listen" tab: everything ready to play, in one list. My news, episodes in
 * progress, your stations, new episodes and recently played stations.
 */
@Composable
fun HomeScreen(
    radioViewModel: RadioViewModel,
    podcastViewModel: PodcastViewModel,
    newsViewModel: NewsViewModel,
    currentMediaId: String?,
    onPlayStation: (Station) -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onOpenPodcast: (feedUrl: String) -> Unit,
    onPlayNews: () -> Unit,
    onFindPodcasts: () -> Unit,
    onFindStations: () -> Unit,
    onOpenSchedule: () -> Unit = {},
    onOpenScheduleCheck: (java.time.LocalDate) -> Unit = {},
) {
    val inProgress by podcastViewModel.inProgress.collectAsStateWithLifecycle()
    val latest by podcastViewModel.latest.collectAsStateWithLifecycle()
    val subscriptions by podcastViewModel.subscriptions.collectAsStateWithLifecycle()
    val favorites by radioViewModel.favorites.collectAsStateWithLifecycle()
    val recent by radioViewModel.recent.collectAsStateWithLifecycle()
    val top by radioViewModel.topItaly.collectAsStateWithLifecycle()
    val favoriteIds by radioViewModel.favoriteIds.collectAsStateWithLifecycle()
    val newsFeeds by newsViewModel.feeds.collectAsStateWithLifecycle()
    val newsWaiting by newsViewModel.waiting.collectAsStateWithLifecycle()
    val newsLoading by newsViewModel.loading.collectAsStateWithLifecycle()
    var pickNews by remember { mutableStateOf(false) }
    val marks by com.rossradio.app.schedule.ScheduleMarks.marks.collectAsStateWithLifecycle()
    val rules by com.rossradio.app.schedule.ScheduleMarks.rules.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
    ) {
        item {
            NewsCard(
                feeds = newsFeeds,
                waiting = newsWaiting,
                loading = newsLoading,
                onPlay = onPlayNews,
                onEdit = { pickNews = true },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        // Radio Radicale's schedule, for whoever listens to it (or has ticked programmes).
        val listensToRadicale = (favorites + recent).any { com.rossradio.app.schedule.RadioRadicale.isRadioRadicale(it.name) }
        if (listensToRadicale || marks.isNotEmpty() || rules.isNotEmpty()) {
            item(key = "rr-schedule") {
                com.rossradio.app.ui.schedule.RadioRadicaleCard(
                    onOpenSchedule = onOpenSchedule,
                    onOpenCheck = onOpenScheduleCheck,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                )
            }
        }
        if (inProgress.isNotEmpty()) {
            item { SectionTitle("Continue listening", modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) }
            items(inProgress.take(3), key = { "continue:" + it.id }) { episode ->
                ContinueCard(
                    episode = episode,
                    isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                    onClick = { onPlayEpisode(episode) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        // Your favourite stations; without any, what Italy listens to.
        val onAir = favorites.ifEmpty { top.take(10) }
        if (onAir.isNotEmpty()) {
            item {
                SectionTitle(
                    if (favorites.isNotEmpty()) "Your stations" else "On air now",
                    modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp),
                    action = "Find more",
                    onAction = onFindStations,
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
        }
        if (latest.isNotEmpty()) {
            item {
                SectionTitle(
                    "New episodes",
                    modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp),
                    action = "Find more",
                    onAction = onFindPodcasts,
                )
            }
            items(latest.take(15), key = { "new:" + it.id }) { episode ->
                NewEpisodeRow(
                    episode = episode,
                    isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                    onPlay = { onPlayEpisode(episode) },
                    onToggleCompleted = { podcastViewModel.setCompleted(episode.id, !episode.completed) },
                    onOpenPodcast = { onOpenPodcast(episode.feedUrl) },
                    onDownload = { podcastViewModel.download(episode.id) },
                    onRemoveDownload = { podcastViewModel.removeDownload(episode.id) },
                )
            }
        }
        // Recently played stations that are not already among your stations above.
        val recentOthers = recent.filter { it.uuid !in favoriteIds }.take(5)
        if (recentOthers.isNotEmpty()) {
            item { SectionTitle("Recently played", modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) }
            items(recentOthers, key = { "recent:" + it.uuid }) { station ->
                HomeStationRow(station, false, currentMediaId, onPlayStation) { radioViewModel.toggleFavorite(station) }
            }
        }
        if (inProgress.isEmpty() && latest.isEmpty() && subscriptions.isEmpty()) {
            item {
                EmptyHome(
                    text = "Follow a few podcasts and their new episodes will show up here.",
                    action = "Find podcasts",
                    onAction = onFindPodcasts,
                )
            }
        }
    }

    if (pickNews) {
        NewsPickerDialog(
            podcasts = subscriptions,
            selected = newsFeeds,
            onSave = { newsViewModel.setFeeds(it); pickNews = false },
            onDismiss = { pickNews = false },
        )
    }
}

@Composable
private fun ContinueCard(episode: EpisodeWithPodcast, isCurrent: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    UbuntuCard(modifier = modifier.fillMaxWidth(), onClick = onClick) {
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
