package com.rossradio.app.ui.stats

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.covers.StationCovers
import com.rossradio.app.data.db.ListeningEntity
import com.rossradio.app.data.db.ListeningTotal
import com.rossradio.app.data.radio.Station
import com.rossradio.app.ui.components.PillToggle
import com.rossradio.app.ui.components.ProgressLine
import com.rossradio.app.ui.components.UbuntuCard
import com.rossradio.app.ui.player.Artwork
import com.rossradio.app.ui.theme.ubuntu
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class StatsPeriod(val label: String) {
    Week("7 days"),
    Month("30 days"),
    Year("This year"),
    All("All time");

    fun fromDay(today: LocalDate = LocalDate.now()): Long = when (this) {
        Week -> today.minusDays(6).toEpochDay()
        Month -> today.minusDays(29).toEpochDay()
        Year -> today.withDayOfYear(1).toEpochDay()
        All -> Long.MIN_VALUE
    }
}

class StatsViewModel(app: Application) : AndroidViewModel(app) {
    private val rr = app as RossRadioApplication
    private val dao = rr.database.listeningDao()

    val period = MutableStateFlow(StatsPeriod.Month)

    @OptIn(ExperimentalCoroutinesApi::class)
    val totals = period
        .flatMapLatest { dao.totals(it.fromDay()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val bars = period
        .flatMapLatest { p -> dao.perDay(p.fromDay()).map { buildBars(p, it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The podcast whose episodes are shown, or null. */
    val expanded = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val topEpisodes = combine(expanded, period) { key, p -> key to p }
        .flatMapLatest { (key, p) -> if (key == null) flowOf(emptyList()) else dao.topEpisodes(key, p.fromDay()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun playStation(uuid: String, play: (Station) -> Unit) {
        viewModelScope.launch { rr.radio.get(uuid)?.let(play) }
    }
}

/** "2 d 3 h 15 min", "45 min", "< 1 min". */
fun formatListening(seconds: Long): String {
    val minutes = seconds / 60
    if (minutes < 1) return if (seconds > 0) "< 1 min" else "0 min"
    val d = minutes / (24 * 60)
    val h = (minutes / 60) % 24
    val m = minutes % 60
    return buildList {
        if (d > 0) add("$d d")
        if (h > 0) add("$h h")
        if (m > 0 || isEmpty()) add("$m min")
    }.joinToString(" ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    onBack: () -> Unit,
    onPlayStation: (Station) -> Unit,
    onOpenPodcast: (String) -> Unit,
    viewModel: StatsViewModel = viewModel(),
) {
    val period by viewModel.period.collectAsStateWithLifecycle()
    val totals by viewModel.totals.collectAsStateWithLifecycle()
    val covers by StationCovers.covers.collectAsState()
    val bars by viewModel.bars.collectAsStateWithLifecycle()
    val expanded by viewModel.expanded.collectAsStateWithLifecycle()
    val topEpisodes by viewModel.topEpisodes.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val all = totals.orEmpty()
    val radio = all.filter { it.kind == ListeningEntity.RADIO }
    val podcasts = all.filter { it.kind == ListeningEntity.PODCAST }
    val radioSeconds = radio.sumOf { it.seconds }
    val podcastSeconds = podcasts.sumOf { it.seconds }
    val shown = if (tab == 0) radio else podcasts
    val top = shown.firstOrNull()?.seconds ?: 0

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Listening stats") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
        )
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatsPeriod.entries.forEach { p ->
                        FilterChip(selected = p == period, onClick = { viewModel.period.value = p }, label = { Text(p.label) })
                    }
                }
            }
            item {
                UbuntuCard(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "Total listening",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            formatListening(radioSeconds + podcastSeconds),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.ubuntu.accentText,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                        Text(
                            "Radio ${formatListening(radioSeconds)} · Podcasts ${formatListening(podcastSeconds)}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            item {
                StatsChart(
                    bars = bars,
                    perMonth = period == StatsPeriod.Year || period == StatsPeriod.All,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
            }
            item {
                PillToggle(
                    options = listOf("Radio", "Podcasts"),
                    selected = tab,
                    onSelect = { tab = it },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (totals != null && shown.isEmpty()) {
                item {
                    Text(
                        if (all.isEmpty() && period == StatsPeriod.All) {
                            "Nothing yet. Listening time is counted from this version on."
                        } else {
                            "Nothing listened in this period."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
            itemsIndexed(shown, key = { _, t -> t.itemKey }) { index, t ->
                val isRadio = t.kind == ListeningEntity.RADIO
                val uuid = t.itemKey.removePrefix("radio:")
                val art = (if (isRadio) covers[uuid] else null) ?: t.artworkUrl
                Column {
                StatsRow(
                    rank = index + 1,
                    total = t,
                    artwork = art?.let(Uri::parse),
                    fraction = if (top > 0) t.seconds.toFloat() / top else 0f,
                    onClick = {
                        if (isRadio) viewModel.playStation(uuid, onPlayStation)
                        else viewModel.expanded.value = if (expanded == t.itemKey) null else t.itemKey
                    },
                )
                // A podcast's most listened episodes, under it.
                if (!isRadio && expanded == t.itemKey) {
                    Column(modifier = Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 8.dp)) {
                        if (topEpisodes.isEmpty()) {
                            Text(
                                "Episodes are counted from version 1.14 on.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        topEpisodes.forEach { e ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    e.title.ifBlank { "Episode" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    formatListening(e.seconds),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                        androidx.compose.material3.TextButton(
                            onClick = { onOpenPodcast(t.itemKey.removePrefix(ListeningEntity.PODCAST + ":")) },
                        ) { Text("Open podcast", color = MaterialTheme.ubuntu.accentText) }
                    }
                }
                }
            }
        }
    }
}

@Composable
private fun StatsRow(rank: Int, total: ListeningTotal, artwork: Uri?, fraction: Float, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$rank",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(28.dp),
        )
        Artwork(
            uri = artwork,
            isLive = total.kind == ListeningEntity.RADIO,
            key = total.itemKey,
            modifier = Modifier.size(48.dp),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    total.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatListening(total.seconds),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.ubuntu.accentText,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            ProgressLine(fraction = fraction, modifier = Modifier.padding(top = 8.dp))
        }
    }
}
