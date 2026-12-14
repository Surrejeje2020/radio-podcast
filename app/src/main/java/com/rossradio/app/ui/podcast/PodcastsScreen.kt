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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
fun PodcastsScreen(viewModel: PodcastViewModel, onOpenPodcast: (feedUrl: String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val open: (PodcastSummary) -> Unit = { s -> viewModel.open(s) { onOpenPodcast(s.feedUrl) } }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text("Search podcasts") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.onQueryChange("") }) { Icon(Icons.Filled.Clear, contentDescription = "Clear") }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        if (state.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))

        val list = if (state.query.isBlank()) state.top else state.results
        when {
            state.error != null && list.isEmpty() && (state.query.isNotBlank() || subscriptions.isEmpty()) ->
                Message(state.error!!, action = "Retry", onAction = viewModel::retry)
            state.query.isNotBlank() && !state.loading && list.isEmpty() -> Message("No podcasts found.")
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (state.query.isBlank()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Your podcasts", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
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
                            "Open a podcast and tap Follow to see it here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    } else {
                        SubscriptionsRow(subscriptions, onOpen = { onOpenPodcast(it.feedUrl) })
                    }
                }
                item {
                    Text(
                        "Top in Italy",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
            }
            items(list, key = { it.feedUrl }) { podcast ->
                PodcastRow(podcast, onClick = { open(podcast) })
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
            Column(modifier = Modifier.width(96.dp).clickable { onOpen(p) }) {
                Artwork(p.artworkUrl?.let(Uri::parse), isLive = false, modifier = Modifier.size(96.dp))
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
private fun PodcastRow(podcast: PodcastSummary, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(podcast.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                listOf(podcast.author, podcast.genre).filter { it.isNotBlank() }.joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { Artwork(podcast.artworkUrl?.let(Uri::parse), isLive = false, modifier = Modifier.size(56.dp)) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
