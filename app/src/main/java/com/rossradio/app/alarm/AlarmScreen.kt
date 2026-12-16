package com.rossradio.app.alarm

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.rossradio.app.ui.components.PillToggle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.radio.Station
import com.rossradio.app.playback.Media
import com.rossradio.app.ui.components.UbuntuCard
import com.rossradio.app.ui.player.Artwork
import com.rossradio.app.ui.radio.RadioViewModel
import com.rossradio.app.ui.radio.stationArtwork
import com.rossradio.app.ui.theme.ubuntu
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmScreen(onBack: () -> Unit, radioViewModel: RadioViewModel) {
    val context = LocalContext.current
    val alarms by Alarms.alarms.collectAsState()
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    val current = editing?.let { id -> alarms.firstOrNull { it.id == id } }
    BackHandler(enabled = current != null) { editing = null }

    if (current != null) {
        AlarmEditor(current, radioViewModel, onDone = { editing = null })
    } else {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = { Text("Radio alarm") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                ExactAlarmPermission()
                if (alarms.isEmpty()) {
                    Text(
                        "No alarms yet. Add one: it can wake you up with the radio, or just turn a station on at a set time.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                alarms.forEach { alarm ->
                    AlarmCard(
                        alarm,
                        onOpen = { editing = alarm.id },
                        onToggle = { Alarms.save(context, alarm.copy(enabled = it, skipUntil = 0L)) },
                        onSkip = { Alarms.skipNext(context, alarm.id, it) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                OutlinedButton(onClick = { adding = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Add alarm", modifier = Modifier.padding(start = 8.dp))
                }
                Text(
                    "An alarm's radio stops by itself after an hour. If its station is silent, another of your " +
                        "stations plays; without internet, the phone's alarm tone. " +
                        "On Xiaomi phones, if it doesn't ring with the app closed: Settings → Apps → RossRadio → " +
                        "turn on Autostart, and set Battery saver to \"No restrictions\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
                TextButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)),
                    )
                }) { Text("Open RossRadio's app settings", color = MaterialTheme.ubuntu.accentText) }

                // What happened last time: helps when it doesn't play the radio.
                val log = remember { AlarmLog.read(context) }
                if (log.isNotBlank()) {
                    Text("Last alarm", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
                    UbuntuCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            log,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }

    // A new alarm starts from its time; then its page opens for the rest.
    if (adding) {
        TimeDialog(7, 0, onDismiss = { adding = false }) { hour, minute ->
            val alarm = Alarms.create().copy(hour = hour, minute = minute, enabled = true)
            Alarms.save(context, alarm)
            adding = false
            editing = alarm.id
        }
    }
}

/** One alarm in the list: time, days, what it plays, on/off and "Skip next". */
@Composable
private fun AlarmCard(alarm: AlarmConfig, onOpen: () -> Unit, onToggle: (Boolean) -> Unit, onSkip: (Boolean) -> Unit) {
    UbuntuCard(modifier = Modifier.fillMaxWidth(), onClick = onOpen) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "%02d:%02d".format(alarm.hour, alarm.minute),
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (alarm.enabled) MaterialTheme.ubuntu.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        listOf(daysText(alarm.days), if (alarm.wakeUp) "" else "Just plays", alarm.targetTitle.ifBlank { "Last station" })
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                    )
                }
                Switch(checked = alarm.enabled, onCheckedChange = onToggle)
            }
            Text(
                nextText(alarm),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            // Skip one ring (a day off) without turning the alarm off.
            val skipped = alarm.skipped()
            if (alarm.enabled && alarm.days.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (skipped != null) {
                        Text(
                            "Skipping " + dayAndDate(skipped),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onSkip(false) }) { Text("Undo", color = MaterialTheme.ubuntu.accentText) }
                    } else {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { onSkip(true) }) { Text("Skip next", color = MaterialTheme.ubuntu.accentText) }
                    }
                }
            }
        }
    }
}

/** One alarm's page: time and days, wake up or just play, what it plays, the sound. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmEditor(config: AlarmConfig, radioViewModel: RadioViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as RossRadioApplication
    val favorites by radioViewModel.favorites.collectAsStateWithLifecycle()
    val recent by radioViewModel.recent.collectAsStateWithLifecycle()
    val newsFeeds by app.settings.newsFeeds.collectAsStateWithLifecycle()
    var pickTime by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val save: (AlarmConfig) -> Unit = { Alarms.save(context, it) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text(if (config.wakeUp) "Alarm" else "Scheduled radio") },
            navigationIcon = {
                IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
            actions = {
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, contentDescription = "Delete alarm") }
            },
        )
        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            // Time and on/off.
            UbuntuCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "%02d:%02d".format(config.hour, config.minute),
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (config.enabled) MaterialTheme.ubuntu.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).clickable { pickTime = true },
                        )
                        Switch(checked = config.enabled, onCheckedChange = { save(config.copy(enabled = it, skipUntil = 0L)) })
                    }
                    Text(
                        nextText(config),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // All seven days in view, Monday to Sunday: orange rings, grey doesn't.
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AlarmConfig.dayNames.forEach { day ->
                            val on = day.value in config.days
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(CircleShape)
                                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.ubuntu.track)
                                    .selectable(
                                        selected = on,
                                        role = Role.Checkbox,
                                        onClick = { save(config.copy(days = if (on) config.days - day.value else config.days + day.value)) },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).take(2),
                                    fontSize = 13.sp,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Text(
                        if (config.days.isEmpty()) "No day chosen: it rings once." else "Tap the days to choose when it rings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ExactAlarmPermission()

            // Wake up, or just turn the radio on (e.g. the news at 19:00).
            PillToggle(
                options = listOf("Wake me up", "Just play"),
                selected = if (config.wakeUp) 0 else 1,
                onSelect = { save(config.copy(wakeUp = it == 0)) },
                modifier = Modifier.padding(top = 20.dp),
            )
            Text(
                if (config.wakeUp) "Rings as an alarm: also on the speaker with headphones in, Stop and Snooze in the notification."
                else "Just turns the radio on at this time, as if you tapped it: no alarm, no alarm tone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            // What it plays.
            Text(if (config.wakeUp) "Wake up with" else "Play", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            UbuntuCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    val stations = (favorites + recent).distinctBy { it.uuid }.take(20)
                    var first = true
                    if (newsFeeds.isNotEmpty()) {
                        TargetRow(
                            selected = config.target == AlarmConfig.TARGET_NEWS,
                            title = "My news",
                            subtitle = "Today's episodes of your news podcasts",
                            artwork = { Icon(Icons.Filled.Newspaper, contentDescription = null, tint = MaterialTheme.ubuntu.accentText, modifier = Modifier.size(40.dp)) },
                            onClick = { save(config.copy(target = AlarmConfig.TARGET_NEWS, targetTitle = "My news")) },
                        )
                        first = false
                    }
                    stations.forEach { station ->
                        if (!first) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
                        first = false
                        StationTarget(station, config, save)
                    }
                    if (stations.isEmpty() && newsFeeds.isEmpty()) {
                        Text(
                            "Play a station or add favourites first; then choose it here.",
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (config.target == null) {
                Text(
                    "Nothing chosen: it plays the last station you listened to.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            // Volume and fade.
            Text("Sound", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            UbuntuCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Volume: ${config.volume}%")
                    var volume by remember(config.volume) { mutableStateOf(config.volume.toFloat()) }
                    Slider(
                        value = volume,
                        onValueChange = { volume = it },
                        onValueChangeFinished = { save(config.copy(volume = volume.toInt())) },
                        valueRange = 10f..100f,
                    )
                    if (config.wakeUp) Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(value = config.fadeIn, role = Role.Switch) { save(config.copy(fadeIn = it)) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Fade in")
                            Text(
                                "Starts quietly and reaches the volume in a minute.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = config.fadeIn, onCheckedChange = null)
                    }
                }
            }

            OutlinedButton(onClick = { Alarms.test(context, config.id) }, modifier = Modifier.padding(top = 20.dp)) {
                Text("Try it now")
            }
        }
    }

    if (pickTime) {
        TimeDialog(config.hour, config.minute, onDismiss = { pickTime = false }) { hour, minute ->
            save(config.copy(hour = hour, minute = minute, enabled = true, skipUntil = 0L))
            pickTime = false
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this alarm?") },
            text = { Text("%02d:%02d, %s".format(config.hour, config.minute, daysText(config.days))) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDone()
                    Alarms.delete(context, config.id)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(hour: Int, minute: Int, onDismiss: () -> Unit, onSet: (Int, Int) -> Unit) {
    val state = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Alarm time") },
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onSet(state.hour, state.minute) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Android 12+ may need the user's permission for exact alarms. */
@Composable
private fun ExactAlarmPermission() {
    val context = LocalContext.current
    if (!Alarms.canSchedule(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Text(
            "Android needs your permission for RossRadio to ring at an exact time.",
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 12.dp),
        )
        OutlinedButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName)),
            )
        }) { Text("Allow alarms") }
    }
}

/** "Mon–Fri", "Weekends", "Every day", "Mon, Wed", or "Once". */
private fun daysText(days: Set<Int>): String = when {
    days.isEmpty() -> "Once"
    days.size == 7 -> "Every day"
    days == setOf(1, 2, 3, 4, 5) -> "Mon–Fri"
    days == setOf(6, 7) -> "Weekends"
    else -> days.sorted().joinToString(", ") { java.time.DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
}

/** "Monday 22 Dec". */
private fun dayAndDate(at: Long): String {
    val t = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
    return t.format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH))
}

@Composable
private fun StationTarget(station: Station, config: AlarmConfig, save: (AlarmConfig) -> Unit) {
    val id = Media.RADIO_PREFIX + station.uuid
    TargetRow(
        selected = config.target == id,
        title = station.name,
        subtitle = station.tags.take(2).joinToString(", "),
        artwork = { Artwork(stationArtwork(station), isLive = true, key = station.name, modifier = Modifier.size(40.dp), corner = 8.dp) },
        onClick = { save(config.copy(target = id, targetTitle = station.name)) },
    )
}

@Composable
private fun TargetRow(
    selected: Boolean,
    title: String,
    subtitle: String,
    artwork: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        artwork()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        RadioButton(selected = selected, onClick = null)
    }
}

/** "Rings tomorrow at 07:30 · in 9 h 12 min". */
private fun nextText(config: AlarmConfig): String {
    val at = config.next() ?: return if (config.enabled) "No day chosen" else "Off"
    val now = java.time.ZonedDateTime.now()
    val time = java.time.Instant.ofEpochMilli(at).atZone(now.zone)
    val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), time.toLocalDate())
    val day = when (days) {
        0L -> "today"
        1L -> "tomorrow"
        else -> time.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    }
    val minutes = (at - System.currentTimeMillis()) / 60_000
    val inText = if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
    return (if (config.wakeUp) "Rings" else "Plays") + " $day at %02d:%02d · in $inText".format(config.hour, config.minute)
}
