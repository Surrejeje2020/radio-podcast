package com.rossradio.app.ui.podcast

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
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
) {
    val inProgress = episode.positionMs > 0 && !episode.completed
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
            IconButton(onClick = onToggleCompleted) {
                if (episode.completed) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = "Mark as unplayed", tint = MaterialTheme.colorScheme.primary)
                } else {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = "Mark as played", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        modifier = Modifier
            .clickable(onClick = onPlay)
            .alpha(if (episode.completed && !isCurrent) 0.6f else 1f),
    )
}

private fun meta(e: EpisodeWithPodcast): String {
    val length = when {
        e.completed -> "Played"
        e.positionMs > 0 && e.durationMs > 0 -> "${formatMinutes(e.durationMs - e.positionMs)} left"
        e.durationMs > 0 -> formatMinutes(e.durationMs)
        else -> null
    }
    return listOfNotNull(formatDate(e.publishedAt), length).joinToString(" · ")
}

/** "12 Dec 2026", or null when the feed gave no date. */
fun formatDate(epochMs: Long): String? =
    if (epochMs > 0) dateFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())) else null

/** "45 min", "1 h 5 min". */
fun formatMinutes(ms: Long): String {
    val min = (ms / 60_000).coerceAtLeast(1)
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}
