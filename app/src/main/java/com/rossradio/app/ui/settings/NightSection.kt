package com.rossradio.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.Settings
import com.rossradio.app.ui.components.UbuntuCard

private val fromChoices = listOf(21, 22, 23, 0)
private val minuteChoices = listOf(15, 30, 45, 60)

/** Night and headphones: the automatic sleep timer, going back after it, resuming with headphones. */
@Composable
fun NightSection() {
    val settings = (LocalContext.current.applicationContext as RossRadioApplication).settings
    val autoSleep by settings.autoSleep.collectAsStateWithLifecycle()
    val from by settings.autoSleepFrom.collectAsStateWithLifecycle()
    val minutes by settings.autoSleepMinutes.collectAsStateWithLifecycle()
    val rewind by settings.rewindAfterSleep.collectAsStateWithLifecycle()
    val resume by settings.resumeOnHeadphones.collectAsStateWithLifecycle()

    Text("Night and headphones", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
    UbuntuCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            SwitchRow(
                title = "Automatic sleep timer",
                text = "At night, pressing play starts the sleep timer by itself.",
                checked = autoSleep,
                onChange = { settings.setAutoSleep(it) },
            )
            if (autoSleep) {
                ChoiceRow("From", fromChoices, from, { "%02d:00".format(it) }) { settings.setAutoSleep(true, fromHour = it) }
                ChoiceRow("For", minuteChoices, minutes, { "$it min" }) { settings.setAutoSleep(true, minutes = it) }
                Text(
                    "Until %02d:00 in the morning.".format(Settings.AUTO_SLEEP_UNTIL),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            SwitchRow(
                title = "Go back 5 minutes after the sleep timer",
                text = "When it stops a podcast, the episode picks up 5 minutes earlier: the part you half slept through.",
                checked = rewind,
                onChange = settings::setRewindAfterSleep,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            SwitchRow(
                title = "Resume with headphones",
                text = "Unplugging the headphones pauses; plugging them back in (within 30 min) carries on.",
                checked = resume,
                onChange = settings::setResumeOnHeadphones,
            )
        }
    }
}

@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
private fun ChoiceRow(label: String, choices: List<Int>, selected: Int, text: (Int) -> String, onPick: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.padding(end = 4.dp))
        choices.forEach { value ->
            FilterChip(selected = value == selected, onClick = { onPick(value) }, label = { Text(text(value)) })
        }
    }
}
