package com.rossradio.app.ui.songs

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.db.SongEntity
import com.rossradio.app.ui.components.SectionTitle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

class SongsViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = (app as RossRadioApplication).database.songDao()

    val recent = dao.recent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun forStation(stationKey: String): Flow<List<SongEntity>> = dao.forStation(stationKey, 5)

    fun clear() {
        viewModelScope.launch { dao.clear() }
    }
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

private fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime().format(timeFormat)

/** Opens Spotify's search (the app if installed, else the web). */
fun searchSpotify(context: Context, query: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(query))))
    } catch (e: ActivityNotFoundException) {
        openWeb(context, "https://open.spotify.com/search/" + Uri.encode(query))
    }
}

fun searchYouTubeMusic(context: Context, query: String) =
    openWeb(context, "https://music.youtube.com/search?q=" + Uri.encode(query))

private fun openWeb(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/** A song with what you can do with it: search it, or copy it. */
@Composable
fun SongActionsDialog(song: SongEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(song.text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = { Text("${song.stationName} · ${time(song.playedAt)}", color = MaterialTheme.colorScheme.onSurfaceVariant) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { searchSpotify(context, song.text); onDismiss() }) { Text("Search on Spotify") }
                TextButton(onClick = { searchYouTubeMusic(context, song.text); onDismiss() }) { Text("Search on YouTube Music") }
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Song", song.text))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }) { Text("Copy") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

@Composable
fun SongRow(song: SongEntity, showStation: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            time(song.playedAt),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(52.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(song.text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (showStation) {
                Text(song.stationName, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongHistoryScreen(onBack: () -> Unit, viewModel: SongsViewModel = viewModel()) {
    val songs by viewModel.recent.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf<SongEntity?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Song history") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
            actions = {
                if (songs.isNotEmpty()) {
                    IconButton(onClick = { confirmClear = true }) { Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear history") }
                }
            },
        )
        if (songs.isEmpty()) {
            Text(
                "Songs and programmes the stations announce will show up here, with the time you heard them.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            val byDay = songs.groupBy { Instant.ofEpochMilli(it.playedAt).atZone(zone).toLocalDate() }
            byDay.forEach { (day, list) ->
                item(key = "day-$day") {
                    SectionTitle(
                        when (day) {
                            today -> "Today"
                            today.minusDays(1) -> "Yesterday"
                            else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + day.dayOfMonth + " " +
                                day.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
                        },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    )
                }
                items(list, key = { it.id }) { song -> SongRow(song, showStation = true) { chosen = song } }
            }
        }
    }
    chosen?.let { SongActionsDialog(it) { chosen = null } }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the song history?") },
            confirmButton = { TextButton(onClick = { viewModel.clear(); confirmClear = false }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}
