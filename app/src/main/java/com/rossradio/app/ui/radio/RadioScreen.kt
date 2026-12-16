package com.rossradio.app.ui.radio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.data.radio.Station
import com.rossradio.app.playback.Media
import com.rossradio.app.ui.components.PillToggle
import com.rossradio.app.ui.components.SearchEntry
import com.rossradio.app.ui.theme.ubuntu

@Composable
fun RadioScreen(
    viewModel: RadioViewModel,
    currentMediaId: String?,
    onPlay: (Station) -> Unit,
    focusSearch: Boolean = false,
    onSearchFocused: () -> Unit = {},
    besideSearch: (@Composable () -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val favoriteIds by viewModel.favoriteIds.collectAsStateWithLifecycle()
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

    val landscape = com.rossradio.app.ui.components.isLandscape()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            besideSearch?.invoke()
            SearchEntry(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                placeholder = "Search stations",
                focusRequester = focusRequester,
                modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
            )
        }
        val regions: @Composable (Modifier) -> Unit = { modifier ->
            PillToggle(
                options = Region.entries.map { it.label },
                selected = state.region.ordinal,
                onSelect = { viewModel.onRegionChange(Region.entries[it]) },
                modifier = modifier,
            )
        }
        val genres: @Composable (Modifier) -> Unit = { modifier ->
            LazyRow(
                modifier = modifier,
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.tags, key = { it }) { tag ->
                    FilterChip(
                        selected = state.tag == tag,
                        onClick = { viewModel.onTagClick(tag) },
                        label = { Text(tag) },
                        shape = CircleShape,
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            labelColor = MaterialTheme.colorScheme.onSurface,
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = Color.White,
                        ),
                    )
                }
            }
        }
        if (landscape) {
            // Sideways, Italy / Worldwide and the genres share one row to leave room for the list.
            Row(
                modifier = Modifier.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                regions(Modifier.width(280.dp).padding(start = 16.dp))
                genres(Modifier.weight(1f))
            }
        } else {
            regions(Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            genres(Modifier)
        }

        if (state.loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                trackColor = MaterialTheme.ubuntu.track,
            )
        }

        when {
            state.error != null && state.stations.isEmpty() -> Message(state.error!!, action = "Retry", onAction = viewModel::retry)
            !state.loading && state.stations.isEmpty() -> Message("No stations found. Try another search or genre.")
            else -> LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)) {
                items(state.stations, key = { it.uuid }) { station ->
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
}

@Composable
fun Message(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (action != null) {
                Button(onClick = onAction, modifier = Modifier.padding(top = 16.dp)) { Text(action) }
            }
        }
    }
}
