package com.rossradio.app.ui.radio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import com.rossradio.app.playback.Media
import com.rossradio.app.ui.player.Artwork

/** Temporary list to try the player until the radio directory arrives in Phase 3. */
private val testItems = listOf(
    Media.radioStation(
        id = "radioparadise",
        name = "Radio Paradise",
        description = "Eclectic mix · AAC",
        streamUrl = "https://stream.radioparadise.com/aac-128",
    ),
    Media.radioStation(
        id = "somafm-groovesalad",
        name = "SomaFM Groove Salad",
        description = "Ambient / downtempo · MP3",
        streamUrl = "https://ice2.somafm.com/groovesalad-128-mp3",
    ),
    Media.radioStation(
        id = "somafm-secretagent",
        name = "SomaFM Secret Agent",
        description = "Lounge · MP3",
        streamUrl = "https://ice2.somafm.com/secretagent-128-mp3",
    ),
    Media.podcastEpisode(
        id = "sample-1",
        title = "Sample episode (seek test)",
        podcastTitle = "RossRadio test",
        audioUrl = "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-1.mp3",
    ),
)

@Composable
fun TestStreamsScreen(onPlay: (MediaItem) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                "Test streams — the real station directory comes in the next phase.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        items(testItems, key = { it.mediaId }) { item ->
            val live = Media.isLive(item)
            ListItem(
                headlineContent = { Text(item.mediaMetadata.title.toString()) },
                supportingContent = { Text(item.mediaMetadata.artist?.toString().orEmpty()) },
                leadingContent = { Artwork(null, live, Modifier.size(48.dp)) },
                modifier = Modifier.clickable { onPlay(item) },
            )
        }
    }
}
