package com.rossradio.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.rossradio.app.ui.player.MiniPlayer
import com.rossradio.app.ui.player.PlayerScreen
import com.rossradio.app.ui.player.PlayerViewModel
import com.rossradio.app.data.radio.Station
import com.rossradio.app.ui.library.LibraryScreen
import com.rossradio.app.ui.radio.RadioScreen
import com.rossradio.app.ui.radio.RadioViewModel
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.data.podcast.resumePositionMs
import com.rossradio.app.data.podcast.toMediaItem
import com.rossradio.app.ui.podcast.PodcastDetailScreen
import com.rossradio.app.ui.podcast.PodcastDetailViewModel
import com.rossradio.app.ui.podcast.PodcastViewModel
import com.rossradio.app.ui.podcast.PodcastsScreen
import android.net.Uri
import androidx.navigation.NavType
import androidx.navigation.navArgument

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    Radio("radio", "Radio", Icons.Filled.Radio),
    Podcasts("podcasts", "Podcasts", Icons.Filled.Podcasts),
    Library("library", "Library", Icons.Filled.LibraryMusic),
}

private const val PLAYER_ROUTE = "player"
private const val PODCAST_ROUTE = "podcast?feed={feed}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RossRadioApp(
    playerViewModel: PlayerViewModel = viewModel(),
    radioViewModel: RadioViewModel = viewModel(),
    podcastViewModel: PodcastViewModel = viewModel(),
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination
    val onPlayer = current?.route == PLAYER_ROUTE
    val onPodcastPage = current?.route == PODCAST_ROUTE
    val currentTab = if (onPodcastPage) {
        Tab.Podcasts
    } else {
        Tab.entries.firstOrNull { tab -> current?.hierarchy?.any { it.route == tab.route } == true } ?: Tab.Radio
    }
    val player by playerViewModel.state.collectAsStateWithLifecycle()
    val playStation: (Station) -> Unit = { station ->
        playerViewModel.play(station.toMediaItem())
        radioViewModel.onPlayed(station)
    }
    val playEpisode: (EpisodeWithPodcast) -> Unit = { episode ->
        playerViewModel.play(episode.toMediaItem(), episode.resumePositionMs)
    }
    val openPodcast: (String) -> Unit = { feedUrl ->
        navController.navigate("podcast?feed=" + Uri.encode(feedUrl))
    }

    // Scaffold's default content insets cover the status bar, the camera
    // cutout and the gesture bar, so nothing is drawn under the punch-hole.
    Scaffold(
        topBar = {
            if (!onPlayer && !onPodcastPage) CenterAlignedTopAppBar(title = { Text(currentTab.label) })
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
                    NavigationBar {
                        Tab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = tab == currentTab,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Tab.Radio.route,
            modifier = Modifier.padding(padding),
        ) {
            composable(Tab.Radio.route) {
                RadioScreen(radioViewModel, currentMediaId = player.mediaId, onPlay = playStation)
            }
            composable(Tab.Podcasts.route) {
                PodcastsScreen(podcastViewModel, onOpenPodcast = openPodcast)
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
                )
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
                )
            }
        }
    }
}

@Composable
private fun Placeholder(icon: ImageVector, text: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            text,
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
    }
}
