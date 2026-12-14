package com.rossradio.app.ui.library

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.data.radio.Station
import com.rossradio.app.playback.Media
import com.rossradio.app.ui.radio.Message
import com.rossradio.app.ui.radio.RadioViewModel
import com.rossradio.app.ui.radio.StationRow

@Composable
fun LibraryScreen(
    viewModel: RadioViewModel,
    currentMediaId: String?,
    onPlay: (Station) -> Unit,
) {
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()

    if (favorites.isEmpty() && recent.isEmpty()) {
        Message("Tap ☆ on a station to add it to your favourites. Stations you play will show up here too.")
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionHeader("Favourite stations") }
        if (favorites.isEmpty()) {
            item { Hint("No favourites yet — tap ☆ on a station.") }
        }
        items(favorites, key = { "fav-" + it.uuid }) { station ->
            StationRow(
                station = station,
                isFavorite = true,
                isCurrent = currentMediaId == Media.RADIO_PREFIX + station.uuid,
                onPlay = { onPlay(station) },
                onToggleFavorite = { viewModel.toggleFavorite(station) },
            )
        }
        if (recent.isNotEmpty()) {
            item { SectionHeader("Recently played", action = "Clear", onAction = viewModel::clearHistory) }
            items(recent, key = { "recent-" + it.uuid }) { station ->
                StationRow(
                    station = station,
                    isFavorite = station.uuid in favoriteIds,
                    isCurrent = currentMediaId == Media.RADIO_PREFIX + station.uuid,
                    onPlay = { onPlay(station) },
                    onToggleFavorite = { viewModel.toggleFavorite(station) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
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
