package com.rossradio.app.ui.player

import androidx.compose.material3.FilterChip
import com.rossradio.app.playback.Chapter
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.rossradio.app.ui.radio.LocalStationCoverEditor
import com.rossradio.app.ui.radio.playingArtwork
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import com.rossradio.app.ui.components.isLandscape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rossradio.app.ui.components.LiveBadge
import com.rossradio.app.ui.theme.ubuntu

/** Full-screen player. Live radio shows a LIVE badge; episodes get a seek bar and speed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    onSleepTimer: () -> Unit,
    onSkipTo: (Int) -> Unit = {},
    onRemoveFromQueue: (Int) -> Unit = {},
    onMoveUp: (Int) -> Unit = {},
    onClearQueue: () -> Unit = {},
    onSkipSilence: (Boolean) -> Unit = {},
    onEvenVolume: (Boolean) -> Unit = {},
    onGoLive: () -> Unit = {},
    onAddBookmark: (positionMs: Long, note: String) -> Unit = { _, _ -> },
    onOpenSongHistory: () -> Unit = {},
    onNightMode: () -> Unit = {},
    onOpenSchedule: () -> Unit = {},
) {
    var bookmarkAt by remember { mutableStateOf<Long?>(null) }
    bookmarkAt?.let { at ->
        com.rossradio.app.ui.bookmarks.AddBookmarkDialog(
            positionMs = at,
            onSave = { note -> onAddBookmark(at, note); bookmarkAt = null },
            onDismiss = { bookmarkAt = null },
        )
    }
    val title = if (state.isLive) "Live radio" else "Now playing"
    // The cover (a station's cover can be changed by tapping it).
    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        val editCover = LocalStationCoverEditor.current
        val stationId = state.mediaId?.takeIf { it.startsWith("radio:") }?.removePrefix("radio:")
        Artwork(
            playingArtwork(state.mediaId, state.artworkUri),
            state.isLive,
            modifier.then(
                if (stationId != null) {
                    Modifier.clip(RoundedCornerShape(20.dp)).clickable { editCover(stationId, state.title) }
                } else Modifier,
            ),
            corner = 20.dp,
            key = state.title,
        )
    }
    // Title, position and the controls. Compact (sideways): one line each, smaller
    // buttons and no extras, so it all fits beside the cover without scrolling.
    val details: @Composable (Boolean) -> Unit = { compact ->
        Text(
            state.title,
            style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.subtitle.isNotEmpty()) {
            Text(
                state.subtitle,
                style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        state.error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = if (compact) 4.dp else 12.dp),
                textAlign = TextAlign.Center,
                maxLines = if (compact) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(if (compact) 8.dp else 16.dp))

        if (state.isLive && compact) {
            // The LIVE badge and "behind live" on one line.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(40.dp)) {
                LiveBadge()
                if (state.behindLiveMs > 20_000) {
                    Text(
                        com.rossradio.app.ui.bookmarks.formatPosition(state.behindLiveMs) + " behind live",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                    TextButton(onClick = onGoLive) { Text("Go live", color = MaterialTheme.ubuntu.accentText) }
                }
            }
        } else if (state.isLive) {
            LiveBadge()
            // After a pause the station carries on from where it was: show how far behind.
            if (state.behindLiveMs > 20_000) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text(
                        com.rossradio.app.ui.bookmarks.formatPosition(state.behindLiveMs) + " behind live",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onGoLive) { Text("Go live", color = MaterialTheme.ubuntu.accentText) }
                }
            } else if (!state.isPlaying && state.hasMedia) {
                Text(
                    "Paused: Play carries on from here (up to 30 min).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        } else {
            SeekBar(state, onSeekTo)
        }

        Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
        val playSize = if (compact) 64.dp else 80.dp
        val seekSize = if (compact) 48.dp else 56.dp
        Row(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!state.isLive) {
                IconButton(onClick = onSeekBack, modifier = Modifier.size(seekSize)) {
                    Icon(Icons.Filled.Replay10, contentDescription = "Back 10 seconds", modifier = Modifier.size(32.dp))
                }
            }
            Box(contentAlignment = Alignment.Center) {
                FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(playSize)) {
                    Icon(
                        when {
                            state.error != null -> Icons.Filled.Replay
                            state.isPlaying -> Icons.Filled.Pause
                            else -> Icons.Filled.PlayArrow
                        },
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(if (compact) 36.dp else 44.dp),
                    )
                }
                if (state.isBuffering) CircularProgressIndicator(modifier = Modifier.size(playSize + 8.dp))
            }
            if (!state.isLive) {
                IconButton(onClick = onSeekForward, modifier = Modifier.size(seekSize)) {
                    Icon(Icons.Filled.Forward30, contentDescription = "Forward 30 seconds", modifier = Modifier.size(32.dp))
                }
            }
        }
        Row(modifier = Modifier.padding(top = if (compact) 4.dp else 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.isLive) {
                TextButton(onClick = onCycleSpeed) {
                    Text("Speed ${formatSpeed(state.speed)}", color = MaterialTheme.ubuntu.accentText)
                }
            }
            TextButton(onClick = onSleepTimer) {
                Icon(Icons.Filled.Bedtime, contentDescription = null, tint = MaterialTheme.ubuntu.accentText, modifier = Modifier.size(18.dp))
                Text(
                    sleepLabel(state.sleepEndsAt),
                    color = MaterialTheme.ubuntu.accentText,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            if (!state.isLive && state.hasMedia) {
                IconButton(onClick = { bookmarkAt = state.positionMs }) {
                    Icon(
                        androidx.compose.material.icons.Icons.Filled.BookmarkAdd,
                        contentDescription = "Bookmark this moment",
                        tint = MaterialTheme.ubuntu.accentText,
                    )
                }
            }
        }
        if (!compact && !state.isLive && state.hasMedia) {
            Row(modifier = Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.skipSilence,
                    onClick = { onSkipSilence(!state.skipSilence) },
                    label = { Text("Skip silence") },
                )
                FilterChip(
                    selected = state.evenVolume,
                    onClick = { onEvenVolume(!state.evenVolume) },
                    label = { Text("Even volume") },
                )
            }
        }
    }
    // Chapters, the queue and the station's recent songs.
    val extras: @Composable () -> Unit = {
        if (state.chapters.isNotEmpty()) {
            ChapterList(state.chapters, state.positionMs, onSeekTo)
        }
        if (state.upNext.isNotEmpty()) {
            UpNext(state.upNext, onSkipTo, onRemoveFromQueue, onMoveUp, onClearQueue)
        }
        val stationKey = state.mediaId?.takeIf { state.isLive && it.startsWith("radio:") }
        if (stationKey != null) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val radicaleId = remember { context.getSharedPreferences("rr_schedule", android.content.Context.MODE_PRIVATE).getString("station_uuid", null) }
            val isRadicale = com.rossradio.app.schedule.RadioRadicale.isRadioRadicale(state.title + " " + state.subtitle) ||
                (radicaleId != null && stationKey == "radio:$radicaleId")
            if (isRadicale) {
                com.rossradio.app.ui.schedule.RadioRadicaleCard(
                    onOpenSchedule = onOpenSchedule,
                    onOpenCheck = { onOpenSchedule() },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            RecentSongs(stationKey, onOpenSongHistory)
        }
    }

    if (isLandscape()) {
        // Sideways: the cover fills the left half, title and controls on the right.
        Row(modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
            Box(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                artwork(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
            }
            // Fixed, no scrolling: back arrow on top, the player centred below it.
            // Chapters, queue and recent songs stay in the upright view.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = 16.dp, end = 8.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Spacer(Modifier.weight(1f))
                    NightModeButton(onNightMode)
                }
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    details(true)
                }
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            // The screen already sits inside the app's system-bar padding.
            windowInsets = WindowInsets(0),
            title = { Text(title) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = { NightModeButton(onNightMode) },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            artwork(Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f))
            Spacer(Modifier.height(24.dp))
            details(false)
            extras()
        }
    }
}

/** What this station played lately (from its song titles): tap one to find it on Spotify or YouTube Music. */
@Composable
private fun RecentSongs(stationKey: String, onOpenSongHistory: () -> Unit) {
    val songsViewModel: com.rossradio.app.ui.songs.SongsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val flow = remember(stationKey) { songsViewModel.forStation(stationKey) }
    val songs by flow.collectAsState(initial = emptyList())
    var chosen by remember { mutableStateOf<com.rossradio.app.data.db.SongEntity?>(null) }
    if (songs.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        com.rossradio.app.ui.components.SectionTitle(
            "Recently on air",
            action = "History",
            onAction = onOpenSongHistory,
        )
        songs.forEach { song ->
            com.rossradio.app.ui.songs.SongRow(song, showStation = false) { chosen = song }
        }
    }
    chosen?.let { com.rossradio.app.ui.songs.SongActionsDialog(it) { chosen = null } }
}

@Composable
private fun SeekBar(state: PlayerUiState, onSeekTo: (Long) -> Unit) {
    // While the finger is on the slider, show its position instead of the player's.
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.coerceAtLeast(1)
    val fraction = dragging ?: (state.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = fraction,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { onSeekTo((it * duration).toLong()) }
                dragging = null
            },
            enabled = state.durationMs > 0,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime((fraction * duration).toLong()), style = MaterialTheme.typography.labelMedium)
            Text(
                if (state.durationMs > 0) "-" + formatTime(state.durationMs - (fraction * duration).toLong()) else "--:--",
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** "Sleep timer" or "Sleep in 23 min". */
fun sleepLabel(endsAt: Long): String {
    if (endsAt <= 0) return "Sleep timer"
    if (endsAt == Long.MAX_VALUE) return "Sleep at end of episode"
    val min = ((endsAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)
    return "Sleep in $min min"
}

private fun formatSpeed(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}×" else "${speed}×"

/** The queue under the controls: tap to play now, arrow to move up, X to remove. */
@Composable
private fun UpNext(
    entries: List<QueueEntry>,
    onSkipTo: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onMoveUp: (Int) -> Unit,
    onClear: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        com.rossradio.app.ui.components.SectionTitle("Up next · ${entries.size}", action = "Clear", onAction = onClear)
        entries.forEachIndexed { position, entry ->
            com.rossradio.app.ui.components.MediaRow(
                artwork = { Artwork(entry.artworkUri, isLive = false, modifier = Modifier.fillMaxSize(), key = entry.subtitle) },
                title = entry.title,
                subtitle = entry.subtitle,
                onClick = { onSkipTo(entry.index) },
                modifier = Modifier.padding(horizontal = 0.dp),
            ) {
                if (position > 0) {
                    IconButton(onClick = { onMoveUp(entry.index) }) {
                        Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move up")
                    }
                }
                IconButton(onClick = { onRemove(entry.index) }) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove from queue")
                }
            }
        }
    }
}

/** The episode's chapters: the one playing is highlighted, tap one to jump there. */
@Composable
private fun ChapterList(chapters: List<Chapter>, positionMs: Long, onSeekTo: (Long) -> Unit) {
    val current = chapters.indexOfLast { it.startMs <= positionMs }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        com.rossradio.app.ui.components.SectionTitle("Chapters · ${chapters.size}")
        chapters.forEachIndexed { i, chapter ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSeekTo(chapter.startMs) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    formatChapterTime(chapter.startMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(64.dp),
                )
                Text(
                    chapter.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (i == current) MaterialTheme.ubuntu.accentText else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (i == current) androidx.compose.ui.text.font.FontWeight.Bold else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatChapterTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Opens the dark, dimmed night player. */
@Composable
private fun NightModeButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(androidx.compose.material.icons.Icons.Filled.NightsStay, contentDescription = "Night mode")
    }
}
