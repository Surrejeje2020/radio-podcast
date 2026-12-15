package com.rossradio.app.ui.radio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import com.rossradio.app.data.covers.StationCovers
import com.rossradio.app.data.radio.Station
import kotlinx.coroutines.launch

/** Opens the "change picture" dialog for a station: (station id, station name). */
val LocalStationCoverEditor = staticCompositionLocalOf<(String, String) -> Unit> { { _, _ -> } }

/** The picture to show for a station: the user's cover if there is one, else the directory's logo. */
@Composable
fun stationArtwork(station: Station): Uri? {
    val covers by StationCovers.covers.collectAsState()
    return (covers[station.uuid] ?: station.faviconUrl)?.let(Uri::parse)
}

/** Same as [stationArtwork] for whatever is playing: a station's media id is "radio:<id>". */
@Composable
fun playingArtwork(mediaId: String?, fallback: Uri?): Uri? {
    val covers by StationCovers.covers.collectAsState()
    val uuid = mediaId?.takeIf { it.startsWith("radio:") }?.removePrefix("radio:") ?: return fallback
    return covers[uuid]?.let(Uri::parse) ?: fallback
}

/** Provides the station cover dialog to everything inside [content]. */
@Composable
fun StationCoverEditorHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<Pair<String, String>?>(null) }
    var picking by remember { mutableStateOf<String?>(null) }
    val covers by StationCovers.covers.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val uuid = picking
        picking = null
        if (uri != null && uuid != null) scope.launch { runCatching { StationCovers.set(context, uuid, uri) } }
    }

    target?.let { (uuid, name) ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(name) },
            text = { Text("Use your own picture for this station.") },
            confirmButton = {
                TextButton(onClick = {
                    target = null
                    picking = uuid
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text("Choose a picture") }
            },
            dismissButton = {
                if (uuid in covers) {
                    TextButton(onClick = { target = null; StationCovers.clear(uuid) }) { Text("Restore original") }
                } else {
                    TextButton(onClick = { target = null }) { Text("Cancel") }
                }
            },
        )
    }

    CompositionLocalProvider(LocalStationCoverEditor provides { uuid, name -> target = uuid to name }) {
        content()
    }
}
