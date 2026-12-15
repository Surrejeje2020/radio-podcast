package com.rossradio.app.ui.bookmarks

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.db.BookmarkEntity
import com.rossradio.app.data.db.BookmarkWithEpisode
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.ui.components.MediaRow
import com.rossradio.app.ui.player.Artwork
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class BookmarksViewModel(app: Application) : AndroidViewModel(app) {
    private val rr = app as RossRadioApplication
    private val dao = rr.database.bookmarkDao()

    val bookmarks = dao.all().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Saves the moment [positionMs] of the episode whose media id is [mediaId]. */
    fun add(episodeId: String, positionMs: Long, note: String, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val episode = rr.podcasts.episode(episodeId)
            if (episode == null) {
                done(false)
                return@launch
            }
            dao.insert(
                BookmarkEntity(
                    episodeId = episodeId,
                    feedUrl = episode.feedUrl,
                    positionMs = positionMs,
                    note = note.trim(),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            done(true)
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch { dao.delete(id) }
    }

    /** Looks up the episode to play a bookmark. */
    fun open(bookmark: BookmarkWithEpisode, play: (EpisodeWithPodcast, Long) -> Unit) {
        viewModelScope.launch { rr.podcasts.episode(bookmark.episodeId)?.let { play(it, bookmark.positionMs) } }
    }
}

/** "1:02:05" or "12:34". */
fun formatPosition(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s / 60) % 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

@Composable
fun BookmarkRow(bookmark: BookmarkWithEpisode, onPlay: () -> Unit, onDelete: (() -> Unit)? = null) {
    MediaRow(
        artwork = {
            Artwork(bookmark.artworkUrl?.let(Uri::parse), isLive = false, modifier = Modifier.fillMaxSize(), key = bookmark.podcastTitle)
        },
        title = bookmark.note.ifBlank { bookmark.episodeTitle },
        subtitle = formatPosition(bookmark.positionMs) + " · " +
            (if (bookmark.note.isBlank()) bookmark.podcastTitle else bookmark.episodeTitle),
        onClick = onPlay,
    ) {
        if (onDelete != null) {
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete bookmark", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    onBack: () -> Unit,
    onPlay: (EpisodeWithPodcast, Long) -> Unit,
    viewModel: BookmarksViewModel = viewModel(),
) {
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<BookmarkWithEpisode?>(null) }
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Bookmarks") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
        )
        if (bookmarks.isEmpty()) {
            Text(
                "No bookmarks yet. While an episode plays, tap Bookmark in the player to save the moment.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(bookmarks, key = { it.id }) { b ->
                BookmarkRow(b, onPlay = { viewModel.open(b, onPlay) }, onDelete = { confirm = b })
            }
        }
    }
    confirm?.let { b ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete bookmark?") },
            text = { Text(b.note.ifBlank { b.episodeTitle } + " · " + formatPosition(b.positionMs)) },
            confirmButton = { TextButton(onClick = { viewModel.delete(b.id); confirm = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** Saves the current moment, with an optional note. */
@Composable
fun AddBookmarkDialog(positionMs: Long, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bookmark at ${formatPosition(positionMs)}") },
        text = {
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (optional)") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(note) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
