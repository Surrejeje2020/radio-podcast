package com.rossradio.app.ui.settings

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.rossradio.app.ui.theme.ubuntu
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.ui.components.UbuntuCard
import com.rossradio.app.work.Notifications
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val rr = app as RossRadioApplication
    val autoDeleteDays = rr.settings.autoDeleteDays
    val dailyCheck = rr.settings.dailyCheck

    private val _checkMessage = MutableStateFlow<String?>(null)
    val checkMessage = _checkMessage.asStateFlow()

    fun setAutoDeleteDays(days: Int) {
        rr.settings.setAutoDeleteDays(days)
        viewModelScope.launch { runCatching { rr.downloads.cleanUp() } }
    }

    fun setDailyCheck(enabled: Boolean) = rr.settings.setDailyCheck(enabled)
    val weeklySummary = rr.settings.weeklySummary
    fun setWeeklySummary(enabled: Boolean) = rr.settings.setWeeklySummary(enabled)
    val systemColors = rr.settings.systemColors
    fun setSystemColors(enabled: Boolean) = rr.settings.setSystemColors(enabled)

    private val backups = com.rossradio.app.data.backup.BackupManager(app)
    private val _backupMessage = MutableStateFlow<String?>(null)
    val backupMessage = _backupMessage.asStateFlow()

    /** Runs a backup task and shows its result, or why it failed. */
    fun runBackupTask(working: String, task: suspend com.rossradio.app.data.backup.BackupManager.() -> String) {
        viewModelScope.launch {
            _backupMessage.value = working
            _backupMessage.value = runCatching { backups.task() }
                .getOrElse { "Didn't work (${it.message ?: it::class.simpleName})." }
        }
    }

    val podcastIndexKey get() = rr.settings.podcastIndexKey
    val podcastIndexSecret get() = rr.settings.podcastIndexSecret

    private val _indexMessage = MutableStateFlow<String?>(null)
    val indexMessage = _indexMessage.asStateFlow()

    /** Saves the Podcast Index key and tries a search to confirm it works. */
    fun savePodcastIndex(key: String, secret: String) {
        rr.settings.podcastIndexKey = key
        rr.settings.podcastIndexSecret = secret
        if (key.isBlank() || secret.isBlank()) {
            _indexMessage.value = "Podcast Index is off."
            return
        }
        viewModelScope.launch {
            _indexMessage.value = "Checking the key…"
            val test = runCatching {
                com.rossradio.app.data.podcast.PodcastIndexApi(rr.http) { key.trim() to secret.trim() }.search("news")
            }
            _indexMessage.value = test.fold(
                onSuccess = { "Saved. Searches now include Podcast Index." },
                onFailure = { "Saved, but the key didn't work (${it.message ?: "error"})." },
            )
        }
    }

    /** Checks every followed podcast now and notifies like the daily check does. */
    fun checkNow() {
        viewModelScope.launch {
            _checkMessage.value = "Checking…"
            val found = runCatching { rr.podcasts.refreshSubscriptions(maxAgeMs = 0) }
            _checkMessage.value = found.fold(
                onSuccess = { list ->
                    Notifications.showNewEpisodes(getApplication(), list)
                    when (list.size) {
                        0 -> "No new episodes."
                        1 -> "1 new episode."
                        else -> "${list.size} new episodes."
                    }
                },
                onFailure = { "Couldn't check. Are you online?" },
            )
        }
    }
}

private val deleteChoices = listOf(7 to "After 7 days", 15 to "After 15 days", 30 to "After 30 days", 60 to "After 60 days", 0 to "Never")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    updates: com.rossradio.app.update.UpdateViewModel,
    viewModel: SettingsViewModel = viewModel(),
) {
    val days by viewModel.autoDeleteDays.collectAsStateWithLifecycle()
    val daily by viewModel.dailyCheck.collectAsStateWithLifecycle()
    val weekly by viewModel.weeklySummary.collectAsStateWithLifecycle()
    val message by viewModel.checkMessage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            },
        )
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            UpdatesSection(updates)
            NightSection()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) AppearanceSection(viewModel)
            BackupSection(viewModel)
            PodcastIndexSection(viewModel)
            Text("Downloads", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            UbuntuCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 8.dp).selectableGroup()) {
                    Text(
                        "Episodes are removed once you finish them. Remove the others:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    deleteChoices.forEachIndexed { index, (value, label) ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .selectable(selected = days == value, role = Role.RadioButton) { viewModel.setAutoDeleteDays(value) }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, modifier = Modifier.weight(1f))
                            RadioButton(selected = days == value, onClick = null)
                        }
                    }
                    Text(
                        "Counted from the day each episode was downloaded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            Text(
                "New episodes",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp, bottom = 8.dp),
            )
            UbuntuCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .toggleable(value = daily, role = Role.Switch) { enabled ->
                                viewModel.setDailyCheck(enabled)
                                if (enabled && !Notifications.canNotify(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Daily check and notification")
                            Text(
                                "Every morning around 8:00, checks the podcasts you follow and tells you what's new.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = daily,
                            onCheckedChange = null,
                            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                    if (daily && !Notifications.canNotify(context)) {
                        Text(
                            "Notifications are turned off for RossRadio. Allow them in the phone's settings to get the daily summary.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            message ?: "Check all followed podcasts right now.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = viewModel::checkNow, modifier = Modifier.padding(start = 12.dp)) {
                            Text("Check now")
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .toggleable(value = weekly, role = Role.Switch) { enabled ->
                                viewModel.setWeeklySummary(enabled)
                                if (enabled && !Notifications.canNotify(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Weekly summary")
                            Text(
                                "Monday morning: how long you listened last week, your top station and podcast.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = weekly,
                            onCheckedChange = null,
                            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Optional Podcast Index key: the user registers for free and pastes key and secret here. */
@Composable
private fun PodcastIndexSection(viewModel: SettingsViewModel) {
    var key by rememberSaveable { mutableStateOf(viewModel.podcastIndexKey) }
    var secret by rememberSaveable { mutableStateOf(viewModel.podcastIndexSecret) }
    val message by viewModel.indexMessage.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    Text("Podcast Index", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
    UbuntuCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Adds over 4 million podcasts to search. Get a free key and secret at api.podcastindex.org, " +
                    "then paste them here. They stay on this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { uriHandler.openUri("https://api.podcastindex.org/signup") }) {
                Text("Get a free key", color = MaterialTheme.ubuntu.accentText)
            }
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text("API key") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it },
                label = { Text("API secret") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    message ?: if (viewModel.podcastIndexKey.isNotBlank()) "Podcast Index is on." else "Podcast Index is off.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = { viewModel.savePodcastIndex(key, secret) }) { Text("Save") }
            }
        }
    }
}

@Composable
private fun AppearanceSection(viewModel: SettingsViewModel) {
    val systemColors by viewModel.systemColors.collectAsStateWithLifecycle()
    Text("Appearance", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
    UbuntuCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .toggleable(value = systemColors, role = Role.Switch) { viewModel.setSystemColors(it) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("System colors")
                Text(
                    "Use your wallpaper's colors instead of RossRadio's orange.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = systemColors,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.padding(start = 12.dp),
            )
        }
    }
}

@Composable
private fun UpdatesSection(updates: com.rossradio.app.update.UpdateViewModel) {
    val state by updates.state.collectAsStateWithLifecycle()
    Text("App updates", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
    UbuntuCard(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Version ${com.rossradio.app.BuildConfig.VERSION_NAME} (build ${com.rossradio.app.BuildConfig.VERSION_CODE})")
                Text(
                    when {
                        state.checking -> "Checking…"
                        state.available != null -> "${state.available!!.name} is available."
                        else -> state.message ?: "RossRadio checks for new versions when it starts."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.available != null) {
                OutlinedButton(onClick = updates::install, enabled = state.progress == null, modifier = Modifier.padding(start = 12.dp)) {
                    Text(state.progress?.let { "${(it * 100).toInt()}%" } ?: "Install")
                }
            } else {
                OutlinedButton(onClick = updates::checkNow, enabled = !state.checking, modifier = Modifier.padding(start = 12.dp)) {
                    Text("Check")
                }
            }
        }
    }
    Spacer(Modifier.height(20.dp))
}

/** Backup and restore everything, and OPML to move podcasts to or from other apps. */
@Composable
private fun BackupSection(viewModel: SettingsViewModel) {
    val message by viewModel.backupMessage.collectAsStateWithLifecycle()
    val today = java.time.LocalDate.now().toString()
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.runBackupTask("Saving backup…") { backup(uri) }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.runBackupTask("Restoring…") { restore(uri) }
    }
    val saveOpml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        if (uri != null) viewModel.runBackupTask("Exporting…") { exportOpml(uri) }
    }
    val openOpml = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.runBackupTask("Importing…") { importOpml(uri) }
    }
    Text("Backup", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
    UbuntuCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Save followed podcasts, listening progress, stations, settings and your covers in one file, " +
                    "for example on Google Drive. Restoring adds them to what is on the phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { saveBackup.launch("RossRadio-backup-$today.zip") }) { Text("Back up") }
                OutlinedButton(onClick = { openBackup.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }) { Text("Restore") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
            Text(
                "OPML moves the list of podcasts you follow to or from another podcast app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { saveOpml.launch("RossRadio-podcasts.opml") }) { Text("Export OPML") }
                OutlinedButton(onClick = { openOpml.launch(arrayOf("*/*")) }) { Text("Import OPML") }
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.ubuntu.accentText)
            }
        }
    }
    Spacer(Modifier.height(20.dp))
}
