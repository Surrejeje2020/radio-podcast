package com.rossradio.app.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.rossradio.app.MainActivity
import com.rossradio.app.RossRadioApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plays audio in the background. Media3 shows the notification, lock-screen and
 * headset controls from this session; Android Auto will browse it in Phase 5.
 */
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val podcasts by lazy { (application as RossRadioApplication).podcasts }

    // Last known progress of the episode playing, saved to the database so the
    // next play resumes there.
    private var trackedEpisodeId: String? = null
    private var trackedPositionMs = 0L
    private var trackedDurationMs = 0L

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        session = MediaLibrarySession.Builder(this, player, Callback())
            .setSessionActivity(openApp)
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) saveProgress()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                saveProgress() // the previous episode, from the last tick
                track(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) saveProgress(ended = true)
            }
        })

        scope.launch {
            var ticks = 0
            while (isActive) {
                delay(1_000)
                if (player.isPlaying) {
                    track(player)
                    if (++ticks % 10 == 0) saveProgress()
                }
            }
        }
    }

    private fun track(player: Player) {
        val id = player.currentMediaItem?.mediaId
        if (id == null || !id.startsWith(Media.EPISODE_PREFIX)) {
            trackedEpisodeId = null
            return
        }
        trackedEpisodeId = id.removePrefix(Media.EPISODE_PREFIX)
        trackedPositionMs = player.currentPosition
        trackedDurationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
    }

    private fun saveProgress(ended: Boolean = false) {
        val player = session?.player
        // Prefer the live position when the tracked episode is still the current item.
        if (player != null && player.currentMediaItem?.mediaId == trackedEpisodeId?.let { Media.EPISODE_PREFIX + it }) {
            track(player)
        }
        val id = trackedEpisodeId ?: return
        val position = trackedPositionMs
        val duration = trackedDurationMs
        scope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { podcasts.saveProgress(id, position, duration, ended) }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        saveProgress()
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private class Callback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("RossRadio")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build(),
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map(Media::resolve).toMutableList())
    }

    companion object {
        const val ROOT_ID = "root"
    }
}
