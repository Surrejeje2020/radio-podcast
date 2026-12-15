@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.rossradio.app.ui.podcast

import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.rossradio.app.ui.player.LocalEpisodeQueue
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.rossradio.app.data.db.DownloadEntity
import com.rossradio.app.ui.theme.ubuntu
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.ui.player.Artwork
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/**
 * One episode. [showPodcast] adds the podcast's artwork and name, for lists
 * that mix podcasts (Library).
 */
@Composable
fun EpisodeRow(
    episode: EpisodeWithPodcast,
    isCurrent: Boolean,
    showPodcast: Boolean,
    onPlay: () -> Unit,
    onToggleCompleted: () -> Unit,
    onDownload: () -> Unit = {},
    onRemoveDownload: () -> Unit = {},
) {
    val inProgress = episode.positionMs > 0 && !episode.completed
    val queue = LocalEpisodeQueue.current
    var menu by remember { mutableStateOf(false) }
    Box {
    ListItem(
        overlineContent = if (showPodcast) {
            { Text(episode.podcastTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
        headlineContent = {
            Text(
                episode.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = {
            Column {
                Text(meta(episode), maxLines = 1)
                if (inProgress && episode.durationMs > 0) {
                    LinearProgressIndicator(
                        progress = { (episode.positionMs.toFloat() / episode.durationMs).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
            }
        },
        leadingContent = when {
            isCurrent -> {
                { Icon(Icons.Filled.Equalizer, contentDescription = "Playing", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp)) }
            }
            showPodcast -> {
                { Artwork((episode.artworkUrl ?: episode.podcastArtworkUrl)?.let(Uri::parse), isLive = false, modifier = Modifier.size(48.dp)) }
            }
            else -> null
        },
        trailingContent = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            DownloadButton(episode, onDownload, onRemoveDownload)
            IconButton(onClick = onToggleCompleted) {
                if (episode.completed) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Mark as unplayed", tint = MaterialTheme.colorScheme.primary)
                } else {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = "Mark as played", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
          }
        },
        modifier = Modifier
            .combinedClickable(onClick = onPlay, onLongClick = { menu = true })
            .alpha(if (episode.completed && !isCurrent) 0.6f else 1f),
    )
    // Long press: queue the episode.
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        DropdownMenuItem(text = { Text("Play next") }, onClick = { menu = false; queue.playNext(episode) })
        DropdownMenuItem(text = { Text("Add to queue") }, onClick = { menu = false; queue.addToQueue(episode) })
    }
    }
}

/**
 * Download states: arrow to start, ring with progress (tap to cancel), orange
 * tick when saved (tap to remove), warning when it failed (tap to retry).
 */
@Composable
fun DownloadButton(episode: EpisodeWithPodcast, onDownload: () -> Unit, onRemoveDownload: () -> Unit) {
    var confirmRemove by remember { mutableStateOf(false) }
    when {
        episode.isDownloaded -> IconButton(onClick = { confirmRemove = true }) {
            Icon(Icons.Filled.DownloadDone, contentDescription = "Downloaded. Remove download", tint = MaterialTheme.colorScheme.primary)
        }
        episode.isDownloading -> IconButton(onClick = onRemoveDownload) {
            Box(contentAlignment = Alignment.Center) {
                val total = episode.downloadTotal ?: 0
                if (total > 0) {
                    CircularProgressIndicator(
                        progress = { ((episode.downloadBytes ?: 0).toFloat() / total).coerceIn(0f, 1f) },
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 2.5.dp,
                        trackColor = MaterialTheme.ubuntu.track,
                    )
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                }
                Icon(Icons.Filled.Close, contentDescription = "Cancel download", modifier = Modifier.size(14.dp))
            }
        }
        episode.downloadState == DownloadEntity.FAILED -> IconButton(onClick = onDownload) {
            Icon(Icons.Filled.ErrorOutline, contentDescription = "Download failed. Try again", tint = MaterialTheme.colorScheme.error)
        }
        else -> IconButton(onClick = onDownload) {
            Icon(Icons.Filled.Download, contentDescription = "Download", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove download?") },
            text = { Text("The episode stays in the list and can still be streamed.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; onRemoveDownload() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

private fun meta(e: EpisodeWithPodcast): String {
    val length = when {
        e.completed -> "Played"
        e.positionMs > 0 && e.durationMs > 0 -> "${formatMinutes(e.durationMs - e.positionMs)} left"
        e.durationMs > 0 -> formatMinutes(e.durationMs)
        else -> null
    }
    val saved = when {
        e.isDownloaded -> "Downloaded"
        e.isDownloading -> (e.downloadTotal ?: 0).takeIf { it > 0 }?.let { "Downloading ${(e.downloadBytes ?: 0) * 100 / it}%" } ?: "Downloading"
        else -> null
    }
    return listOfNotNull(formatDate(e.publishedAt), length, saved).joinToString(" · ")
}

/** "12 Dec 2026", or null when the feed gave no date. */
fun formatDate(epochMs: Long): String? =
    if (epochMs > 0) dateFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())) else null

/** "45 min", "1 h 5 min". */
fun formatMinutes(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(1)
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}
