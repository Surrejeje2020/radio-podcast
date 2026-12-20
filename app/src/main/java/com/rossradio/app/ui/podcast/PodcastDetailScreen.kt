package com.rossradio.app.ui.podcast

import androidx.compose.material.icons.filled.MoreVert
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.rossradio.app.data.podcast.isCustomArtwork
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.playback.Media
import com.rossradio.app.ui.player.Artwork

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodcastDetailScreen(
    viewModel: PodcastDetailViewModel,
    currentMediaId: String?,
    onBack: () -> Unit,
    onPlay: (EpisodeWithPodcast) -> Unit,
) {
    val podcast by viewModel.podcast.collectAsStateWithLifecycle()
    val episodes by viewModel.episodes.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()

    var topMenu by remember { mutableStateOf(false) }
    var confirmAllPlayed by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) PodcastSettingsDialog(viewModel, onDismiss = { showSettings = false })
    if (confirmAllPlayed) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmAllPlayed = false },
            title = { Text("Mark all as played?") },
            text = { Text("Every episode of this podcast is marked as played and its downloads are removed.") },
            confirmButton = {
                TextButton(onClick = { confirmAllPlayed = false; viewModel.markAllPlayed() }) { Text("Mark all") }
            },
            dismissButton = { TextButton(onClick = { confirmAllPlayed = false }) { Text("Cancel") } },
        )
    }
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text(podcast?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
            actions = {
                IconButton(onClick = viewModel::refresh, enabled = !loading) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                }
                Box {
                    IconButton(onClick = { topMenu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Podcast settings") },
                            onClick = { topMenu = false; showSettings = true },
                        )
                        DropdownMenuItem(
                            text = { Text("Mark all as played") },
                            enabled = episodes.isNotEmpty(),
                            onClick = { topMenu = false; confirmAllPlayed = true },
                        )
                    }
                }
            },
        )
        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                val p = podcast
                Row(modifier = Modifier.padding(16.dp)) {
                    CoverPicker(
                        artworkUrl = p?.artworkUrl,
                        enabled = p != null,
                        onPick = viewModel::setCover,
                        onRestore = viewModel::restoreCover,
                    )
                    Column(modifier = Modifier.padding(start = 16.dp)) {
                        Text(p?.title.orEmpty(), style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (!p?.author.isNullOrBlank()) {
                            Text(p!!.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                        val subscribed = p?.subscribedAt != null
                        if (subscribed) {
                            OutlinedButton(onClick = viewModel::toggleSubscribed, modifier = Modifier.padding(top = 8.dp)) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Following", modifier = Modifier.padding(start = 6.dp))
                            }
                        } else {
                            Button(onClick = viewModel::toggleSubscribed, enabled = p != null, modifier = Modifier.padding(top = 8.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Follow", modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                    }
                }
            }
            val description = podcast?.description.orEmpty()
            if (description.isNotBlank()) {
                item { ExpandableText(description) }
            }
            error?.let { msg ->
                item {
                    Row(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(msg, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f).padding(top = 12.dp))
                        TextButton(onClick = viewModel::refresh) { Text("Retry") }
                    }
                }
            }
            item {
                Text(
                    if (episodes.isEmpty()) (if (loading) "Loading episodes…" else "No episodes") else "${episodes.size} " + if (com.rossradio.app.data.podcast.isAudiobook(viewModel.feedUrl)) "chapters" else "episodes",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            items(episodes, key = { it.id }) { episode ->
                EpisodeRow(
                    episode = episode,
                    isCurrent = currentMediaId == Media.EPISODE_PREFIX + episode.id,
                    showPodcast = false,
                    onPlay = { onPlay(episode) },
                    onToggleCompleted = { viewModel.setCompleted(episode.id, !episode.completed) },
                    onDownload = { viewModel.download(episode.id) },
                    onRemoveDownload = { viewModel.removeDownload(episode.id) },
                )
            }
        }
    }
}

@Composable
private fun ExpandableText(text: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .animateContentSize()
            .padding(horizontal = 16.dp),
    )
}

/** The podcast's cover; tapping it lets you choose your own picture or go back to the original. */
@Composable
private fun CoverPicker(artworkUrl: String?, enabled: Boolean, onPick: (Uri) -> Unit, onRestore: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onPick(uri)
    }
    Box {
        Box(modifier = Modifier.size(120.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled) { menu = true }) {
            Artwork(artworkUrl?.let(Uri::parse), isLive = false, modifier = Modifier.fillMaxSize())
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Edit, contentDescription = "Change cover", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Choose a picture") },
                onClick = {
                    menu = false
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
            if (isCustomArtwork(artworkUrl)) {
                DropdownMenuItem(text = { Text("Restore original cover") }, onClick = { menu = false; onRestore() })
            }
        }
    }
}

/** Settings for this podcast only: new-episode notifications and auto-delete. */
@Composable
private fun PodcastSettingsDialog(viewModel: PodcastDetailViewModel, onDismiss: () -> Unit) {
    val notify by viewModel.notify.collectAsStateWithLifecycle()
    val autoNext by viewModel.autoNext.collectAsStateWithLifecycle()
    val days by viewModel.deleteDays.collectAsStateWithLifecycle()
    val general = viewModel.generalDeleteDays
    val generalLabel = if (general > 0) "$general days" else "never"
    val choices: List<Pair<Int?, String>> = listOf(
        null to "As in Settings ($generalLabel)",
        7 to "After 7 days",
        15 to "After 15 days",
        30 to "After 30 days",
        0 to "Never",
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Podcast settings") },
        text = {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.setNotify(!notify) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("New episode notifications", modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = notify, onCheckedChange = viewModel::setNotify)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.setAutoNext(!autoNext) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Play the next episode automatically")
                        Text(
                            "When one ends and nothing is queued, the following unplayed episode starts.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    androidx.compose.material3.Switch(checked = autoNext, onCheckedChange = viewModel::setAutoNext)
                }
                Text(
                    "Delete downloaded episodes:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                choices.forEach { (value, label) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.setDeleteDays(value) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = days == value, onClick = { viewModel.setDeleteDays(value) })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
