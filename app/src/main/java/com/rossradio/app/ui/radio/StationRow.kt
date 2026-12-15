package com.rossradio.app.ui.radio

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.rossradio.app.data.radio.Station
import com.rossradio.app.ui.components.MediaRow
import com.rossradio.app.ui.player.Artwork

@Composable
fun StationRow(
    station: Station,
    isFavorite: Boolean,
    isCurrent: Boolean,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val editCover = LocalStationCoverEditor.current
    MediaRow(
        artwork = {
            Artwork(stationArtwork(station), isLive = true, modifier = Modifier.fillMaxSize(), key = station.name)
        },
        title = station.name,
        subtitle = listOf(station.details, station.tags.take(3).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · "),
        onClick = onPlay,
        onLongClick = { editCover(station.uuid, station.name) },
        highlighted = isCurrent,
    ) {
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = if (isFavorite) "Remove from favourites" else "Add to favourites",
                tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
