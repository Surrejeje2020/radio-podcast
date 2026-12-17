package com.rossradio.app.ui.podcast

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import com.rossradio.app.ui.components.MediaRow
import com.rossradio.app.ui.components.SearchEntry
import com.rossradio.app.ui.components.SectionTitle
import com.rossradio.app.ui.theme.ubuntu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.data.db.PodcastEntity
import com.rossradio.app.data.podcast.PodcastSummary
import com.rossradio.app.ui.player.Artwork
import com.rossradio.app.ui.radio.Message

@Composable
fun PodcastsScreen(
    viewModel: PodcastViewModel,
    onOpenPodcast: (feedUrl: String) -> Unit,
    onPlayEpisode: (com.rossradio.app.data.db.EpisodeWithPodcast) -> Unit = {},
    currentMediaId: String? = null,
    focusSearch: Boolean = false,
    onSearchFocused: () -> Unit = {},
    besideSearch: (@Composable () -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val episodeMatches by viewModel.episodeMatches.collectAsStateWithLifecycle()
    var showAllEpisodes by androidx.compose.runtime.saveable.rememberSaveable(state.query) { androidx.compose.runtime.mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(focusSearch) {
        if (focusSearch) {
            focusRequester.requestFocus()
            // Also when the field kept its focus but the keyboard was closed.
            keyboard?.show()
            onSearchFocused()
        }
    }
    val followed = remember(subscriptions) { subscriptions.mapTo(HashSet()) { it.feedUrl } }
    // Coming back to the tab tries the chart again if it failed.
    LaunchedEffect(Unit) { if (state.topError != null || state.top.isEmpty()) viewModel.retryTop() }
    val open: (PodcastSummary) -> Unit = { s -> viewModel.open(s) { onOpenPodcast(s.feedUrl) } }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            besideSearch?.invoke()
            SearchEntry(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                placeholder = "Search podcasts or paste a link",
                focusRequester = focusRequester,
                modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
            )
        }
        if (state.loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), trackColor = MaterialTheme.ubuntu.track)
        }

        val list = if (state.query.isBlank()) state.top else state.results
        val episodeHits = if (state.query.isBlank()) emptyList() else episodeMatches
        when {
            state.error != null && list.isEmpty() && episodeHits.isEmpty() && (state.query.isNotBlank() || subscriptions.isEmpty()) ->
                Message(state.error!!, action = "Retry", onAction = viewModel::retry)
            state.query.isNotBlank() && !state.loading && list.isEmpty() && episodeHits.isEmpty() -> Message("No podcasts found.")
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
            // Searching: podcasts from the directories first (what you are looking for),
            // then matches in the episodes of the podcasts you follow.
            if (state.query.isNotBlank()) {
                item(key = "pods-title") {
                    SectionTitle("Podcasts", modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp))
                }
                if (list.isEmpty()) {
                    item(key = "pods-empty") {
                        Text(
                            when {
                                state.loading -> "Searching…"
                                state.error != null -> state.error!!
                                else -> "No podcasts found."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (state.error != null && !state.loading) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        if (state.error != null && !state.loading) {
                            androidx.compose.material3.TextButton(onClick = viewModel::retry, modifier = Modifier.padding(start = 4.dp)) { Text("Retry") }
                        }
                    }
                }
            }
            if (state.query.isBlank()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Your podcasts", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (state.refreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp).padding(2.dp), strokeWidth = 2.dp)
                        } else if (subscriptions.isNotEmpty()) {
                            IconButton(onClick = { viewModel.refreshSubscriptions() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Check for new episodes")
                            }
                        }
                    }
                }
                item {
                    if (subscriptions.isEmpty()) {
                        Text(
                            "Tap ⊕ next to a podcast, or open it and tap Follow, to see it here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    } else {
                        SubscriptionsRow(subscriptions, onOpen = { onOpenPodcast(it.feedUrl) })
                    }
                }
                item {
                    SectionTitle(
                        "Top in Italy",
                        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp),
                        action = if (state.topError != null) "Retry" else null,
                        onAction = viewModel::retryTop,
                    )
                }
                state.topError?.let { problem ->
                    item {
                        Text(
                            problem,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            items(list, key = { it.feedUrl }) { podcast ->
                val following = podcast.feedUrl in followed
                PodcastRow(
                    podcast,
                    following = following,
                    onClick = { open(podcast) },
                    onToggleFollow = { viewModel.toggleFollow(podcast, following) },
                )
            }
            if (episodeHits.isNotEmpty()) {
                item(key = "eps-title") {
                    SectionTitle(
                        "In podcasts you follow",
                        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp),
                        action = when {
                            episodeHits.size <= 3 -> null
                            showAllEpisodes -> "Show less"
                            else -> "Show all ${episodeHits.size}"
                        },
                        onAction = { showAllEpisodes = !showAllEpisodes },
                    )
                }
                val shown = if (showAllEpisodes) episodeHits else episodeHits.take(3)
                items(shown, key = { "ep-" + it.id }) { episode ->
                    EpisodeRow(
                        episode = episode,
                        isCurrent = currentMediaId == com.rossradio.app.playback.Media.EPISODE_PREFIX + episode.id,
                        showPodcast = true,
                        onPlay = { onPlayEpisode(episode) },
                        onToggleCompleted = { viewModel.setCompleted(episode.id, !episode.completed) },
                        onDownload = { viewModel.download(episode.id) },
                        onRemoveDownload = { viewModel.removeDownload(episode.id) },
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun SubscriptionsRow(podcasts: List<PodcastEntity>, onOpen: (PodcastEntity) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(podcasts, key = { it.feedUrl }) { p ->
            Column(modifier = Modifier.width(96.dp).clip(RoundedCornerShape(12.dp)).clickable { onOpen(p) }) {
                Artwork(p.artworkUrl?.let(Uri::parse), isLive = false, modifier = Modifier.size(96.dp), corner = 12.dp, key = p.title)
                Text(
                    p.title,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun PodcastRow(podcast: PodcastSummary, following: Boolean, onClick: () -> Unit, onToggleFollow: () -> Unit) {
    MediaRow(
        artwork = {
            Artwork(podcast.artworkUrl?.let(Uri::parse), isLive = false, modifier = Modifier.fillMaxSize(), key = podcast.title)
        },
        title = podcast.title,
        subtitle = listOf(podcast.author, podcast.genre).filter { it.isNotBlank() }.joinToString(" · "),
        onClick = onClick,
        actions = {
            IconButton(onClick = onToggleFollow) {
                Icon(
                    if (following) Icons.Filled.CheckCircle else Icons.Outlined.AddCircleOutline,
                    contentDescription = if (following) "Unfollow" else "Follow",
                    tint = if (following) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
    )
}
