package com.rossradio.app.ui.library

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.rossradio.app.ui.components.LiveBadge
import com.rossradio.app.ui.components.PillToggle
import com.rossradio.app.ui.components.UbuntuCard
import com.rossradio.app.ui.theme.ubuntu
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
import com.rossradio.app.ui.components.SectionTitle
import com.rossradio.app.ui.player.Artwork
import com.rossradio.app.ui.podcast.EpisodeRow
import com.rossradio.app.ui.podcast.PodcastViewModel
import com.rossradio.app.ui.radio.Message
import com.rossradio.app.ui.radio.LocalStationCoverEditor
import com.rossradio.app.ui.radio.RadioViewModel
import com.rossradio.app.ui.radio.stationArtwork
import kotlinx.coroutines.launch

/** Your collections: podcasts you follow, favourite stations and listening history. */
@Composable
fun LibraryScreen(
    radioViewModel: RadioViewModel,
    podcastViewModel: PodcastViewModel,
    currentMediaId: String?,
    onPlayStation: (Station) -> Unit,
    onPlayEpisode: (EpisodeWithPodcast) -> Unit,
    onOpenPodcast: (feedUrl: String) -> Unit,
    initialMode: LibraryMode = LibraryMode.Podcasts,
    bookmarksViewModel: com.rossradio.app.ui.bookmarks.BookmarksViewModel? = null,
    onPlayAt: (EpisodeWithPodcast, Long) -> Unit = { _, _ -> },
    onOpenBookmarks: () -> Unit = {},
) {
    val bookmarks = bookmarksViewModel?.bookmarks?.collectAsStateWithLifecycle()?.value.orEmpty()
    val subscriptions by podcastViewModel.subscriptions.collectAsStateWithLifecycle()
    val played by podcastViewModel.played.collectAsStateWithLifecycle()
    val downloads by podcastViewModel.downloads.collectAsStateWithLifecycle()
    val downloadsBytes by podcastViewModel.downloadsBytes.collectAsStateWithLifecycle()
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    val favorites by radioViewModel.favorites.collectAsStateWithLifecycle()
    val recent by radioViewModel.recent.collectAsStateWithLifecycle()
    val favoriteIds by radioViewModel.favoriteIds.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = context.applicationContext as com.rossradio.app.RossRadioApplication
    val recordings by remember { app.database.podcastDao().recordings() }.collectAsStateWithLifecycle(emptyList())
    val recording by com.rossradio.app.schedule.RecordingService.active.collectAsStateWithLifecycle()
    var deleteRecording by remember { mutableStateOf<EpisodeWithPodcast?>(null) }

    deleteRecording?.let { rec ->
        AlertDialog(
            onDismissRequest = { deleteRecording = null },
            title = { Text("Delete this recording?") },
            text = { Text(rec.title) },
            confirmButton = {
                TextButton(onClick = {
                    deleteRecording = null
                    app.appScope.launch {
                        app.downloads.remove(rec.id)
                        app.database.podcastDao().deleteEpisode(rec.id)
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteRecording = null }) { Text("Cancel") } },
        )
    }

    if (subscriptions.isEmpty() && recordings.isEmpty() && recording.isEmpty() && favorites.isEmpty() && recent.isEmpty() && played.isEmpty() && downloads.isEmpty()) {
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
    // Sideways the covers get smaller: more of them per row, so more is in view without scrolling.
    val columns = if (com.rossradio.app.ui.components.isLandscape()) 6 else 3
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            PillToggle(
                options = LibraryMode.entries.map { it.label },
                selected = mode.ordinal,
                onSelect = { mode = LibraryMode.entries[it] },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            )
        }
        when (mode) {
            LibraryMode.Podcasts -> {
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

                if (bookmarks.isNotEmpty()) {
                    item {
                        SectionTitle(
                            "Bookmarks",
                            modifier = header,
                            action = if (bookmarks.size > 3) "See all (${bookmarks.size})" else "Manage",
                            onAction = onOpenBookmarks,
                        )
                    }
                    items(bookmarks.take(3), key = { "bm-" + it.id }) { b ->
                        com.rossradio.app.ui.bookmarks.BookmarkRow(b, onPlay = { bookmarksViewModel?.open(b, onPlayAt) })
                    }
                }

                item { SectionTitle("Podcasts you follow", modifier = header) }
                if (subscriptions.isEmpty()) {
                    item { Hint("Open a podcast and tap Follow.") }
                }
                gridRows("sub", subscriptions.chunked(columns), columns) { p ->
                    GridCard(
                        artworkUrl = p.artworkUrl,
                        artworkKey = p.title,
                        isLive = false,
                        title = p.title,
                        subtitle = p.author,
                        highlighted = false,
                        onClick = { onOpenPodcast(p.feedUrl) },
                    )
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

            LibraryMode.Recordings -> {
                if (recording.isNotEmpty()) {
                    item { SectionTitle("Recording now", modifier = header) }
                    items(recording, key = { "recnow-" + it.key }) { r ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFE53935)))
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(r.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("until " + com.rossradio.app.ui.schedule.clock(r.until), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { com.rossradio.app.schedule.RecordingService.stop(context, r.key) }) { Text("Stop") }
                        }
                    }
                }
                item { SectionTitle("Recordings", modifier = header) }
                if (recordings.isEmpty()) {
                    item { Hint("Open the Radio Radicale schedule from the Listen tab and tap a programme to record it.") }
                }
                items(recordings, key = { "rec-" + it.id }) { episode ->
                    EpisodeRow(
                        episode = episode,
                        isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                        showPodcast = false,
                        onPlay = { onPlayEpisode(episode) },
                        onToggleCompleted = { podcastViewModel.setCompleted(episode.id, !episode.completed) },
                        onDownload = {},
                        onRemoveDownload = { deleteRecording = episode },
                    )
                }
            }

            LibraryMode.Radio -> {
                item { SectionTitle("Favourite stations", modifier = header) }
                if (favorites.isEmpty()) {
                    item { Hint("Tap ☆ on a station to keep it here.") }
                }
                gridRows("fav", favorites.chunked(columns), columns) { station ->
                    StationGridCard(station, true, currentMediaId, onPlayStation) { radioViewModel.toggleFavorite(station) }
                }

                if (recent.isNotEmpty()) {
                    item { SectionTitle("Recently played", modifier = header, action = "Clear", onAction = radioViewModel::clearHistory) }
                    gridRows("recent", recent.chunked(columns), columns) { station ->
                        StationGridCard(station, station.uuid in favoriteIds, currentMediaId, onPlayStation) {
                            radioViewModel.toggleFavorite(station)
                        }
                    }
                }
            }
        }
    }
}

enum class LibraryMode(val label: String) { Podcasts("Podcasts"), Radio("Radio"), Recordings("Recordings") }

/** Lays a list out as rows of [columns] equal cells inside a LazyColumn. */
private fun <T> LazyListScope.gridRows(prefix: String, rows: List<List<T>>, columns: Int, cell: @Composable (T) -> Unit) {
    itemsIndexed(rows, key = { i, _ -> "$prefix-row-$i" }) { _, row ->
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            row.forEach { Box(modifier = Modifier.weight(1f)) { cell(it) } }
            repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun StationGridCard(
    station: Station,
    isFavorite: Boolean,
    currentMediaId: String?,
    onPlay: (Station) -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val editCover = LocalStationCoverEditor.current
    GridCard(
        artworkUrl = stationArtwork(station)?.toString(),
        artworkKey = station.name,
        isLive = true,
        title = station.name,
        subtitle = listOf(station.tags.firstOrNull().orEmpty(), station.countryCode).filter { it.isNotBlank() }.joinToString(" · "),
        highlighted = currentMediaId == Media.RADIO_PREFIX + station.uuid,
        onClick = { onPlay(station) },
        onLongClick = { editCover(station.uuid, station.name) },
        overlay = {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onToggleFavorite),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    contentDescription = if (isFavorite) "Remove from favourites" else "Add to favourites",
                    tint = if (isFavorite) MaterialTheme.colorScheme.primary else Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
    )
}

/** Square cover with title and subtitle underneath, as in the Home cards. */
@Composable
private fun GridCard(
    artworkUrl: String?,
    artworkKey: String,
    isLive: Boolean,
    title: String,
    subtitle: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    UbuntuCard(modifier = Modifier.fillMaxWidth(), onClick = onClick, onLongClick = onLongClick) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box {
                Artwork(
                    artworkUrl?.let(Uri::parse),
                    isLive = isLive,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                    key = artworkKey,
                )
                if (isLive) LiveBadge(modifier = Modifier.padding(5.dp))
                overlay()
            }
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 16.sp,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (highlighted) MaterialTheme.ubuntu.accentText else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                subtitle,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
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
