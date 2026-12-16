package com.rossradio.app.ui

import android.widget.Toast
import androidx.compose.runtime.CompositionLocalProvider
import com.rossradio.app.ui.player.EpisodeQueue
import com.rossradio.app.ui.player.LocalEpisodeQueue
import com.rossradio.app.playback.PlaybackService
import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.fillMaxSize
import com.rossradio.app.ui.components.PillToggle
import com.rossradio.app.ui.home.NewsViewModel
import kotlinx.coroutines.launch
import com.rossradio.app.MainActivity
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.work.Notifications
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.rossradio.app.BuildConfig
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.data.podcast.resumePositionMs
import com.rossradio.app.data.podcast.toMediaItem
import com.rossradio.app.data.radio.Station
import com.rossradio.app.ui.home.HomeMode
import com.rossradio.app.update.CrashReportDialog
import com.rossradio.app.update.CrashReporter
import com.rossradio.app.update.UpdateDialog
import com.rossradio.app.update.UpdateViewModel
import com.rossradio.app.ui.home.HomeScreen
import com.rossradio.app.ui.library.LibraryMode
import com.rossradio.app.ui.library.LibraryScreen
import com.rossradio.app.ui.player.MiniPlayer
import com.rossradio.app.ui.player.PlayerScreen
import com.rossradio.app.ui.player.PlayerViewModel
import com.rossradio.app.ui.player.sleepLabel
import com.rossradio.app.ui.podcast.PodcastDetailScreen
import com.rossradio.app.ui.podcast.PodcastDetailViewModel
import com.rossradio.app.ui.podcast.PodcastViewModel
import com.rossradio.app.ui.podcast.PodcastsScreen
import com.rossradio.app.ui.radio.RadioScreen
import com.rossradio.app.ui.radio.RadioViewModel
import com.rossradio.app.ui.settings.SettingsScreen
import com.rossradio.app.ui.theme.ubuntu

private enum class Tab(val route: String, val label: String, val title: String, val icon: ImageVector) {
    Listen("listen", "Listen", "RossRadio", Icons.Filled.Headphones),
    Search("search", "Search", "Search", Icons.Filled.Search),
    Library("library", "Library", "Library", Icons.Filled.LibraryMusic),
}

private const val PLAYER_ROUTE = "player"
private const val PODCAST_ROUTE = "podcast?feed={feed}"
private const val SETTINGS_ROUTE = "settings"
private const val STATS_ROUTE = "stats"
private const val ALARM_ROUTE = "alarm"
private const val BOOKMARKS_ROUTE = "bookmarks"
private const val SONGS_ROUTE = "songs"
private const val PREFS = "rossradio"
private const val PREF_HOME_MODE = "home_mode"

@Composable
fun RossRadioApp(
    playerViewModel: PlayerViewModel = viewModel(),
    radioViewModel: RadioViewModel = viewModel(),
    podcastViewModel: PodcastViewModel = viewModel(),
    updateViewModel: UpdateViewModel = viewModel(),
    newsViewModel: NewsViewModel = viewModel(),
    bookmarksViewModel: com.rossradio.app.ui.bookmarks.BookmarksViewModel = viewModel(),
    shortcut: String? = null,
    onShortcutHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination
    val onPlayer = current?.route == PLAYER_ROUTE
    val onPodcastPage = current?.route == PODCAST_ROUTE || current?.route == SETTINGS_ROUTE || current?.route == STATS_ROUTE || current?.route == ALARM_ROUTE || current?.route == BOOKMARKS_ROUTE || current?.route == SONGS_ROUTE
    // A podcast page belongs to the tab it was opened from.
    var lastTab by remember { mutableStateOf(Tab.Listen) }
    val currentTab = Tab.entries.firstOrNull { tab -> current?.hierarchy?.any { it.route == tab.route } == true } ?: lastTab
    SideEffect { lastTab = currentTab }
    val player by playerViewModel.state.collectAsStateWithLifecycle()

    // Home's Podcasts / Live radio switch is remembered between launches.
    var homeMode by remember { mutableStateOf(loadHomeMode(context)) }
    // Set by the header's search button; the tab it opens focuses its search field.
    var focusSearch by remember { mutableStateOf(false) }
    var showSleepDialog by rememberSaveable { mutableStateOf(false) }
    var showAbout by rememberSaveable { mutableStateOf(false) }

    // Ask once for notifications, used by the daily new-episode summary.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val settings = (context.applicationContext as RossRadioApplication).settings
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && settings.dailyCheck.value &&
            !settings.askedForNotifications && !Notifications.canNotify(context)
        ) {
            settings.askedForNotifications = true
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // New version on GitHub, and the details of a crash from the last run.
    val update by updateViewModel.state.collectAsStateWithLifecycle()
    var crashReport by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        crashReport = CrashReporter.pending(context)
        updateViewModel.checkAtLaunch()
    }

    val playStation: (Station) -> Unit = { station ->
        playerViewModel.play(station.toMediaItem())
        radioViewModel.onPlayed(station)
    }
    val playEpisode: (EpisodeWithPodcast) -> Unit = { episode ->
        playerViewModel.play(episode.toMediaItem(), episode.resumePositionMs)
    }
    // A bookmark: the episode from that moment.
    val playEpisodeAt: (EpisodeWithPodcast, Long) -> Unit = { episode, position ->
        playerViewModel.play(episode.toMediaItem(), position.coerceAtLeast(1))
        if (playerViewModel.state.value.mediaId == com.rossradio.app.playback.Media.EPISODE_PREFIX + episode.id) {
            playerViewModel.seekTo(position)
        }
    }
    // "My news": check the chosen podcasts, then play their newest episodes in a row.
    val scope = rememberCoroutineScope()
    val playNews: suspend () -> Unit = {
        val episodes = newsViewModel.prepare()
        if (newsViewModel.feeds.value.isEmpty()) {
            Toast.makeText(context, "Choose your news podcasts first", Toast.LENGTH_SHORT).show()
        } else if (episodes.isEmpty()) {
            Toast.makeText(context, "You're up to date: no new news episodes", Toast.LENGTH_SHORT).show()
        } else {
            playEpisode(episodes.first())
            episodes.drop(1).asReversed().forEach { playerViewModel.playNext(it.toMediaItem()) }
            Toast.makeText(context, "My news: ${episodes.size} episodes", Toast.LENGTH_SHORT).show()
        }
    }

    // App icon shortcuts: last station, the episode in progress, or My news.
    LaunchedEffect(shortcut) {
        val action = shortcut ?: return@LaunchedEffect
        onShortcutHandled()
        if (action == MainActivity.ACTION_OPEN_ALARM) {
            navController.navigate(ALARM_ROUTE) { launchSingleTop = true }
            return@LaunchedEffect
        }
        if (action == MainActivity.ACTION_OPEN_STATS) {
            navController.navigate(STATS_ROUTE) { launchSingleTop = true }
            return@LaunchedEffect
        }
        val app = context.applicationContext as RossRadioApplication
        playerViewModel.awaitReady()
        when (action) {
            MainActivity.ACTION_PLAY_LAST_STATION ->
                runCatching { app.radio.recentNow().firstOrNull() }.getOrNull()?.let(playStation)
            MainActivity.ACTION_CONTINUE_EPISODE ->
                runCatching { app.podcasts.inProgressNow().firstOrNull() }.getOrNull()?.let(playEpisode)
            MainActivity.ACTION_PLAY_NEWS -> playNews()
        }
        navController.navigate(PLAYER_ROUTE) { launchSingleTop = true }
    }

    val openPodcast: (String) -> Unit = { feedUrl ->
        navController.navigate("podcast?feed=" + Uri.encode(feedUrl))
    }
    val goTo: (Tab) -> Unit = { tab -> navController.navigateToTab(tab) }

    val episodeQueue = remember(playerViewModel) {
        object : EpisodeQueue {
            override fun playNext(episode: EpisodeWithPodcast) {
                playerViewModel.playNext(episode.toMediaItem())
                Toast.makeText(context, "Plays next", Toast.LENGTH_SHORT).show()
            }
            override fun addToQueue(episode: EpisodeWithPodcast) {
                playerViewModel.addToQueue(episode.toMediaItem())
                Toast.makeText(context, "Added to queue", Toast.LENGTH_SHORT).show()
            }
        }
    }

    CompositionLocalProvider(LocalEpisodeQueue provides episodeQueue) {
    Scaffold(
        topBar = {
            if (!onPlayer && !onPodcastPage) {
                HeaderBar(
                    title = currentTab.title,
                    sleepEndsAt = player.sleepEndsAt,
                    onSearch = {
                        focusSearch = true
                        if (currentTab != Tab.Search) goTo(Tab.Search)
                    },
                    onSleepTimer = { showSleepDialog = true },
                    onAbout = { showAbout = true },
                    onSettings = { navController.navigate(SETTINGS_ROUTE) { launchSingleTop = true } },
                    onStats = { navController.navigate(STATS_ROUTE) { launchSingleTop = true } },
                    onAlarm = { navController.navigate(ALARM_ROUTE) { launchSingleTop = true } },
                    onSongs = { navController.navigate(SONGS_ROUTE) { launchSingleTop = true } },
                )
            }
        },
        bottomBar = {
            if (!onPlayer) {
                Column {
                    if (player.hasMedia) {
                        MiniPlayer(
                            state = player,
                            onOpen = { navController.navigate(PLAYER_ROUTE) { launchSingleTop = true } },
                            onPlayPause = playerViewModel::togglePlayPause,
                            onClose = playerViewModel::stop,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.ubuntu.hairline)
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp) {
                        Tab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = tab == currentTab,
                                onClick = { goTo(tab) },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = {
                                    Text(
                                        tab.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (tab == currentTab) FontWeight.Bold else FontWeight.Medium,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Tab.Listen.route,
            modifier = Modifier.padding(padding),
        ) {
            composable(Tab.Listen.route) {
                HomeScreen(
                    radioViewModel = radioViewModel,
                    podcastViewModel = podcastViewModel,
                    newsViewModel = newsViewModel,
                    currentMediaId = player.mediaId,
                    onPlayStation = playStation,
                    onPlayEpisode = playEpisode,
                    onOpenPodcast = openPodcast,
                    onPlayNews = { scope.launch { playNews() } },
                    onFindPodcasts = {
                        homeMode = HomeMode.Podcasts
                        saveHomeMode(context, HomeMode.Podcasts)
                        goTo(Tab.Search)
                    },
                    onFindStations = {
                        homeMode = HomeMode.Radio
                        saveHomeMode(context, HomeMode.Radio)
                        goTo(Tab.Search)
                    },
                )
            }
            composable(Tab.Search.route) {
                // One tab to find both: a switch between podcasts and radio.
                Column(modifier = Modifier.fillMaxSize()) {
                    PillToggle(
                        options = listOf("Podcasts", "Radio"),
                        selected = if (homeMode == HomeMode.Radio) 1 else 0,
                        onSelect = {
                            val mode = if (it == 1) HomeMode.Radio else HomeMode.Podcasts
                            homeMode = mode
                            saveHomeMode(context, mode)
                        },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (homeMode == HomeMode.Radio) {
                            RadioScreen(
                                radioViewModel,
                                currentMediaId = player.mediaId,
                                onPlay = playStation,
                                focusSearch = focusSearch,
                                onSearchFocused = { focusSearch = false },
                            )
                        } else {
                            PodcastsScreen(
                                podcastViewModel,
                                onOpenPodcast = openPodcast,
                                onPlayEpisode = playEpisode,
                                currentMediaId = player.mediaId,
                                focusSearch = focusSearch,
                                onSearchFocused = { focusSearch = false },
                            )
                        }
                    }
                }
            }
            composable(
                PODCAST_ROUTE,
                arguments = listOf(navArgument("feed") { type = NavType.StringType }),
            ) {
                val detail: PodcastDetailViewModel = viewModel()
                PodcastDetailScreen(
                    viewModel = detail,
                    currentMediaId = player.mediaId,
                    onBack = { navController.popBackStack() },
                    onPlay = playEpisode,
                )
            }
            composable(Tab.Library.route) {
                LibraryScreen(
                    radioViewModel = radioViewModel,
                    podcastViewModel = podcastViewModel,
                    currentMediaId = player.mediaId,
                    onPlayStation = playStation,
                    onPlayEpisode = playEpisode,
                    onOpenPodcast = openPodcast,
                    initialMode = if (homeMode == HomeMode.Radio) LibraryMode.Radio else LibraryMode.Podcasts,
                    bookmarksViewModel = bookmarksViewModel,
                    onPlayAt = playEpisodeAt,
                    onOpenBookmarks = { navController.navigate(BOOKMARKS_ROUTE) { launchSingleTop = true } },
                )
            }
            composable(BOOKMARKS_ROUTE) {
                com.rossradio.app.ui.bookmarks.BookmarksScreen(
                    onBack = { navController.popBackStack() },
                    onPlay = playEpisodeAt,
                    viewModel = bookmarksViewModel,
                )
            }
            composable(ALARM_ROUTE) {
                com.rossradio.app.alarm.AlarmScreen(
                    onBack = { navController.popBackStack() },
                    radioViewModel = radioViewModel,
                )
            }
            composable(SONGS_ROUTE) {
                com.rossradio.app.ui.songs.SongHistoryScreen(onBack = { navController.popBackStack() })
            }
            composable(STATS_ROUTE) {
                com.rossradio.app.ui.stats.StatsScreen(
                    onBack = { navController.popBackStack() },
                    onPlayStation = playStation,
                    onOpenPodcast = openPodcast,
                )
            }
            composable(SETTINGS_ROUTE) {
                SettingsScreen(onBack = { navController.popBackStack() }, updates = updateViewModel)
            }
            composable(PLAYER_ROUTE) {
                PlayerScreen(
                    state = player,
                    onBack = { navController.popBackStack() },
                    onPlayPause = playerViewModel::togglePlayPause,
                    onSeekBack = playerViewModel::seekBack,
                    onSeekForward = playerViewModel::seekForward,
                    onSeekTo = playerViewModel::seekTo,
                    onCycleSpeed = playerViewModel::cycleSpeed,
                    onSleepTimer = { showSleepDialog = true },
                    onSkipTo = playerViewModel::skipTo,
                    onRemoveFromQueue = playerViewModel::removeFromQueue,
                    onMoveUp = playerViewModel::moveUp,
                    onClearQueue = playerViewModel::clearQueue,
                    onSkipSilence = playerViewModel::setSkipSilence,
                    onEvenVolume = playerViewModel::setEvenVolume,
                    onGoLive = playerViewModel::goLive,
                    onOpenSongHistory = { navController.navigate(SONGS_ROUTE) { launchSingleTop = true } },
                    onAddBookmark = { position, note ->
                        val id = player.mediaId?.removePrefix(com.rossradio.app.playback.Media.EPISODE_PREFIX)
                        if (id != null) {
                            bookmarksViewModel.add(id, position, note) { ok ->
                                Toast.makeText(context, if (ok) "Bookmark saved" else "Couldn't save the bookmark", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            }
        }
    }

    }

    if (showSleepDialog) {
        SleepTimerDialog(
            active = player.sleepEndsAt > 0,
            canEndWithEpisode = player.hasMedia && !player.isLive,
            onPick = { minutes ->
                playerViewModel.setSleepTimer(minutes)
                showSleepDialog = false
            },
            onDismiss = { showSleepDialog = false },
        )
    }
    if (showAbout) AboutDialog(onDismiss = { showAbout = false })
    UpdateDialog(update, onInstall = updateViewModel::install, onLater = updateViewModel::later)
    crashReport?.let { report ->
        CrashReportDialog(report, onDone = {
            CrashReporter.clear(context)
            crashReport = null
        })
    }
}

private fun NavHostController.navigateToTab(tab: Tab) {
    navigate(tab.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** GNOME-style header: bold title on the left, search and the main menu on the right. */
@Composable
private fun HeaderBar(
    title: String,
    sleepEndsAt: Long,
    onSearch: () -> Unit,
    onSleepTimer: () -> Unit,
    onAbout: () -> Unit,
    onSettings: () -> Unit,
    onStats: () -> Unit,
    onSongs: () -> Unit,
    onAlarm: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .height(56.dp)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (sleepEndsAt > 0) {
                TextButton(onClick = onSleepTimer) {
                    Text(sleepLabel(sleepEndsAt), color = MaterialTheme.ubuntu.accentText, fontSize = 13.sp)
                }
            }
            IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, contentDescription = "Search") }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.Menu, contentDescription = "Main menu") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(sleepLabel(sleepEndsAt)) },
                        onClick = { menuOpen = false; onSleepTimer() },
                    )
                    DropdownMenuItem(
                        text = { Text("Radio alarm") },
                        onClick = { menuOpen = false; onAlarm() },
                    )
                    DropdownMenuItem(
                        text = { Text("Listening stats") },
                        onClick = { menuOpen = false; onStats() },
                    )
                    DropdownMenuItem(
                        text = { Text("Song history") },
                        onClick = { menuOpen = false; onSongs() },
                    )
                    DropdownMenuItem(
                        text = { Text("Settings") },
                        onClick = { menuOpen = false; onSettings() },
                    )
                    DropdownMenuItem(
                        text = { Text("About RossRadio") },
                        onClick = { menuOpen = false; onAbout() },
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.ubuntu.hairline)
    }
}

private val sleepChoices = listOf(15, 30, 45, 60, 90)

@Composable
private fun SleepTimerDialog(active: Boolean, canEndWithEpisode: Boolean, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var choice by remember { mutableStateOf(30) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column(modifier = Modifier.selectableGroup()) {
                Text(
                    "Playback pauses after:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                val choices = if (canEndWithEpisode) sleepChoices + PlaybackService.SLEEP_END_OF_ITEM else sleepChoices
                choices.forEach { minutes ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .selectable(selected = choice == minutes, role = Role.RadioButton, onClick = { choice = minutes }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == minutes, onClick = null)
                        Text(
                            if (minutes == PlaybackService.SLEEP_END_OF_ITEM) "End of episode" else "$minutes minutes",
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(choice) }) { Text("Start") } },
        dismissButton = {
            if (active) {
                TextButton(onClick = { onPick(0) }) { Text("Turn off") }
            } else {
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("RossRadio") },
        text = {
            Column {
                Text("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                Text(
                    "Podcasts and live radio, on the phone and in the car with Android Auto. Episodes can be downloaded for offline listening.",
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    "Radio stations: radio-browser.info, a free community directory.\n" +
                        "Podcast search and charts: Apple's public podcast directory. Episodes come straight from each podcast's own feed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    "Typeface: Ubuntu, under the Ubuntu Font Licence.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun loadHomeMode(context: Context): HomeMode =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_HOME_MODE, null)
        ?.let { name -> HomeMode.entries.firstOrNull { it.name == name } } ?: HomeMode.Podcasts

private fun saveHomeMode(context: Context, mode: HomeMode) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PREF_HOME_MODE, mode.name).apply()
}
