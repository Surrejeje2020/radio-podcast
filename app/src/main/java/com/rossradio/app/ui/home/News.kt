package com.rossradio.app.ui.home

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.data.db.PodcastEntity
import com.rossradio.app.ui.components.UbuntuCard
import com.rossradio.app.ui.player.Artwork
import com.rossradio.app.ui.theme.ubuntu
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** "My news": a few chosen podcasts whose newest episodes play one after the other. */
class NewsViewModel(app: Application) : AndroidViewModel(app) {
    private val rr = app as RossRadioApplication

    val feeds: StateFlow<List<String>> = rr.settings.newsFeeds

    /** What a tap on Play would start now (without checking the feeds again). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val waiting: StateFlow<List<EpisodeWithPodcast>> =
        combine(feeds, rr.podcasts.latest) { f, _ -> f }
            .mapLatest { f -> runCatching { rr.podcasts.newsEpisodes(f, refreshFirst = false) }.getOrDefault(emptyList()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    fun setFeeds(feeds: List<String>) = rr.settings.setNewsFeeds(feeds)

    /** Checks the feeds for today's episodes, then returns what to play, in order. */
    suspend fun prepare(): List<EpisodeWithPodcast> {
        _loading.value = true
        return try {
            rr.podcasts.newsEpisodes(feeds.value, refreshFirst = true)
        } finally {
            _loading.value = false
        }
    }
}

@Composable
fun NewsCard(
    feeds: List<String>,
    waiting: List<EpisodeWithPodcast>,
    loading: Boolean,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    UbuntuCard(modifier = modifier.fillMaxWidth(), onClick = if (feeds.isEmpty()) onEdit else null) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Filled.Newspaper,
                contentDescription = null,
                tint = MaterialTheme.ubuntu.accentText,
                modifier = Modifier.size(32.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("My news", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        feeds.isEmpty() -> "Pick a few news podcasts: one tap plays their latest episodes in a row."
                        loading -> "Checking for today's episodes…"
                        waiting.isEmpty() -> "You're up to date. Tap play to check again."
                        else -> "${waiting.size} new · " + waiting.joinToString(", ") { it.podcastTitle }
                    },
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (feeds.isEmpty()) {
                TextButton(onClick = onEdit) { Text("Set up", color = MaterialTheme.ubuntu.accentText, fontWeight = FontWeight.Bold) }
            } else {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = "Choose news podcasts", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.size(40.dp).padding(6.dp), strokeWidth = 3.dp)
                } else {
                    Button(onClick = onPlay, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Play my news", tint = Color.White)
                    }
                }
            }
        }
    }
}

/** Ticks podcasts for "My news"; they play in the order they were ticked. */
@Composable
fun NewsPickerDialog(
    podcasts: List<PodcastEntity>,
    selected: List<String>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val chosen = remember { mutableStateListOf<String>().apply { addAll(selected) } }
    // Only followed podcasts can be picked; unfollowing one drops it from the news.
    val all = podcasts
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My news") },
        text = {
            Column {
                Text(
                    "Choose podcasts you follow. Each day, play starts their newest unplayed episode, in the order shown by the numbers.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (all.isEmpty()) {
                    Text("Follow some podcasts first, from the Search tab.", style = MaterialTheme.typography.bodyMedium)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(all, key = { it.feedUrl }) { p ->
                        val index = chosen.indexOf(p.feedUrl)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (index >= 0) chosen.remove(p.feedUrl) else chosen.add(p.feedUrl) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(checked = index >= 0, onCheckedChange = null)
                            Artwork(p.artworkUrl?.let(Uri::parse), isLive = false, key = p.title, modifier = Modifier.size(40.dp), corner = 8.dp)
                            Text(
                                p.title,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 14.sp,
                            )
                            if (index >= 0) {
                                Text("${index + 1}", fontWeight = FontWeight.Bold, color = MaterialTheme.ubuntu.accentText)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(chosen.filter { f -> all.any { it.feedUrl == f } }) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
