package com.rossradio.app.ui.player

import androidx.compose.runtime.staticCompositionLocalOf
import com.rossradio.app.data.db.EpisodeWithPodcast

/** "Play next" and "Add to queue", available to every episode list. */
interface EpisodeQueue {
    fun playNext(episode: EpisodeWithPodcast)
    fun addToQueue(episode: EpisodeWithPodcast)
}

val LocalEpisodeQueue = staticCompositionLocalOf<EpisodeQueue> {
    object : EpisodeQueue {
        override fun playNext(episode: EpisodeWithPodcast) = Unit
        override fun addToQueue(episode: EpisodeWithPodcast) = Unit
    }
}
