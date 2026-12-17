package com.rossradio.app.ui.schedule

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.schedule.MarkAction
import com.rossradio.app.schedule.Program
import com.rossradio.app.schedule.RadioRadicale
import com.rossradio.app.schedule.ScheduleMarks
import com.rossradio.app.schedule.ScheduleParser
import com.rossradio.app.ui.components.SectionTitle
import com.rossradio.app.ui.components.UbuntuCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

fun clock(millis: Long): String = Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).format(TIME)

/** Where a day's schedule stands. */
sealed interface DayState {
    data object Loading : DayState
    data object Check : DayState
    data class Failed(val reason: String) : DayState
    data object Ready : DayState
}

/** Loads [date]'s schedule if it isn't on the phone yet; [reload] asks again. */
@Composable
fun rememberDay(date: LocalDate): Pair<DayState, () -> Unit> {
    val context = LocalContext.current
    val days by RadioRadicale.days.collectAsStateWithLifecycle()
    var state by remember(date) { mutableStateOf<DayState>(if (days.containsKey(date.toString())) DayState.Ready else DayState.Loading) }
    var attempt by remember(date) { mutableStateOf(0) }
    LaunchedEffect(date, attempt) {
        // Today's is read again now and then: the site may change it during the day.
        val cached = days.containsKey(date.toString())
        // Today's is read again once in a while (the site adds live sessions during the day).
        if (attempt == 0 && cached && !(date == LocalDate.now(ScheduleParser.ROME) && RadioRadicale.stale(date))) return@LaunchedEffect
        if (!cached) state = DayState.Loading
        state = when (val r = RadioRadicale.fetch(context, date)) {
            is RadioRadicale.Result.Ok -> DayState.Ready
            RadioRadicale.Result.Check -> if (days.containsKey(date.toString())) DayState.Ready else DayState.Check
            is RadioRadicale.Result.Failed -> if (days.containsKey(date.toString())) DayState.Ready else DayState.Failed(r.reason)
        }
    }
    LaunchedEffect(days, date) { if (days.containsKey(date.toString())) state = DayState.Ready }
    return state to { attempt++ }
}

/** The ticked state of a programme: a bell (listen) or a red dot (record). */
@Composable
private fun MarkIcon(program: Program) {
    val marks by ScheduleMarks.marks.collectAsStateWithLifecycle()
    val mark = marks.firstOrNull { it.key == program.key } ?: return
    when (mark.action) {
        MarkAction.LISTEN -> Icon(Icons.Filled.NotificationsActive, "Listen", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        MarkAction.RECORD -> Icon(Icons.Filled.FiberManualRecord, "Record", tint = Color(0xFFE53935), modifier = Modifier.size(20.dp))
    }
}

@Composable
fun ProgramRow(program: Program, now: Long, onClick: () -> Unit) {
    val onAir = now >= program.start && now < program.end
    val past = program.end <= now
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !past, onClick = onClick)
            .background(if (onAir) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            clock(program.start),
            modifier = Modifier.width(56.dp),
            fontWeight = FontWeight.Medium,
            color = if (past) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(
                program.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (past) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (onAir) FontWeight.Bold else FontWeight.Normal,
            )
            if (onAir) Text("On air now", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
        }
        MarkIcon(program)
    }
}

/** Tapped a programme: listen to it, record it, maybe always. */
@Composable
fun ProgramDialog(program: Program, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mark = ScheduleMarks.markFor(program)
    val rule = ScheduleMarks.ruleFor(program.title)
    var always by remember { mutableStateOf(rule != null) }
    val now = System.currentTimeMillis()
    val onAir = now >= program.start
    fun choose(action: MarkAction?) {
        scope.launch {
            // The station is found first, so the radio or the recording can start on time.
            if (action != null) RadioRadicale.station(context)
            ScheduleMarks.set(context, program, action, always)
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(program.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${clock(program.start)} – ${clock(program.end)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChoiceRow(
                    icon = { Icon(Icons.Filled.NotificationsActive, null, tint = MaterialTheme.colorScheme.primary) },
                    title = "Listen",
                    detail = if (onAir) "The radio starts now" else "The radio turns on at ${clock(program.start - ScheduleMarks.LISTEN_EARLY_MS)}",
                    selected = mark?.action == MarkAction.LISTEN,
                    onClick = { choose(MarkAction.LISTEN) },
                )
                ChoiceRow(
                    icon = { Icon(Icons.Filled.FiberManualRecord, null, tint = Color(0xFFE53935)) },
                    title = "Record",
                    detail = (if (onAir) "From now" else "From ${clock(program.start - ScheduleMarks.RECORD_EARLY_MS)}") +
                        " to ${clock(program.end + ScheduleMarks.RECORD_LATE_MS)}, in the background",
                    selected = mark?.action == MarkAction.RECORD,
                    onClick = { choose(MarkAction.RECORD) },
                )
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { always = !always },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = always, onCheckedChange = { always = it })
                    Text("Always, every time \"${program.title}\" is on", fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            if (mark != null || rule != null) TextButton(onClick = { choose(null) }) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ChoiceRow(icon: @Composable () -> Unit, title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, fontWeight = FontWeight.Bold)
            Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A ticking "now", for the on-air highlight. */
@Composable
fun rememberNow(): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** Shown when the site wants its check, or could not be read. */
@Composable
private fun DayProblem(state: DayState, onCheck: () -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (state) {
            DayState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Loading the schedule…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DayState.Check -> {
                Text("Radio Radicale's site wants to check you're not a robot.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onCheck) { Text("Open the site") }
            }
            is DayState.Failed -> {
                Text("Couldn't load the schedule: ${state.reason}.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    TextButton(onClick = onRetry) { Text("Try again") }
                    TextButton(onClick = onCheck) { Text("Open the site") }
                }
            }
            DayState.Ready -> Unit
        }
    }
}

/** On the Listen tab: what's on Radio Radicale now and next. */
@Composable
fun RadioRadicaleCard(onOpenSchedule: () -> Unit, onOpenCheck: (LocalDate) -> Unit, modifier: Modifier = Modifier) {
    val today = LocalDate.now(ScheduleParser.ROME)
    val (state, retry) = rememberDay(today)
    val days by RadioRadicale.days.collectAsStateWithLifecycle()
    val now = rememberNow()
    var tapped by remember { mutableStateOf<Program?>(null) }
    val next = remember(days, now) { RadioRadicale.upcoming(4, now) }
    UbuntuCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            SectionTitle("Today on Radio Radicale", modifier = Modifier.padding(start = 16.dp, end = 4.dp), action = "See all", onAction = onOpenSchedule)
            if (next.isEmpty()) DayProblem(state, onCheck = { onOpenCheck(today) }, onRetry = retry)
            next.forEach { p -> ProgramRow(p, now) { tapped = p } }
        }
    }
    tapped?.let { ProgramDialog(it) { tapped = null } }
}

/** The whole schedule, day by day, with your ticked programmes on top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(onBack: () -> Unit, onOpenCheck: (LocalDate) -> Unit) {
    val today = LocalDate.now(ScheduleParser.ROME)
    var date by remember { mutableStateOf(today) }
    val (state, retry) = rememberDay(date)
    val days by RadioRadicale.days.collectAsStateWithLifecycle()
    val marks by ScheduleMarks.marks.collectAsStateWithLifecycle()
    val rules by ScheduleMarks.rules.collectAsStateWithLifecycle()
    val now = rememberNow()
    var tapped by remember { mutableStateOf<Program?>(null) }
    val programs = remember(days, date) { RadioRadicale.day(date, days) }
    val mine = marks.filter { it.end > now }.sortedBy { it.start }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Radio Radicale schedule") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = retry) { Icon(Icons.Filled.Refresh, "Reload") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (mine.isNotEmpty() || rules.isNotEmpty()) {
                item { SectionTitle("Your programmes", modifier = Modifier.padding(horizontal = 16.dp)) }
                items(mine, key = { "mine-" + it.key }) { m ->
                    val p = Program(m.start, m.end, m.title)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { ProgramRow(p, now) { tapped = p } }
                    }
                    Text(
                        (if (m.start - now > 20 * 60 * 60_000L) DAY.format(Instant.ofEpochMilli(m.start).atZone(java.time.ZoneId.systemDefault())) + " · " else "") +
                            if (m.action == MarkAction.LISTEN) "the radio turns on" else "recorded",
                        modifier = Modifier.padding(start = 72.dp, bottom = 4.dp),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (rules.isNotEmpty()) {
                    item {
                        Text(
                            "Always: " + rules.joinToString(", ") { it.title + if (it.action == MarkAction.RECORD) " (record)" else " (listen)" },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items((-1..6).map { today.plusDays(it.toLong()) }) { d ->
                        FilterChip(
                            selected = d == date,
                            onClick = { date = d },
                            label = { Text(when (d) { today -> "Today"; today.plusDays(1) -> "Tomorrow"; else -> DAY.format(d) }) },
                        )
                    }
                }
            }
            if (programs.isEmpty()) {
                item { DayProblem(state, onCheck = { onOpenCheck(date) }, onRetry = retry) }
            }
            items(programs, key = { it.key }) { p -> ProgramRow(p, now) { tapped = p } }
        }
    }
    tapped?.let { ProgramDialog(it) { tapped = null } }
}

/**
 * Radio Radicale's own page, for when its site asks "are you a robot?": you pass the
 * check yourself, then the schedule is read from the page and the screen closes.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleCheckScreen(date: LocalDate, onDone: () -> Unit) {
    val context = LocalContext.current
    var found by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("radioradicale.it") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        AndroidView(
            modifier = Modifier.fillMaxSize().padding(padding),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            view.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                                val html = runCatching { org.json.JSONArray("[$raw]").getString(0) }.getOrNull() ?: return@evaluateJavascript
                                if (found || ScheduleParser.isChallenge(html)) return@evaluateJavascript
                                val programs = ScheduleParser.parse(html, date)
                                if (programs.isNotEmpty()) {
                                    found = true
                                    RadioRadicale.store(context, date, programs)
                                    onDone()
                                }
                            }
                        }
                    }
                    loadUrl(ScheduleParser.url(date))
                }
            },
        )
    }
}
