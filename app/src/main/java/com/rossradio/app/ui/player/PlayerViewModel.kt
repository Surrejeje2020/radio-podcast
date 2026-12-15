package com.rossradio.app.ui.player

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.rossradio.app.playback.Media
import com.rossradio.app.playback.PlaybackService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayerUiState(
    val hasMedia: Boolean = false,
    val mediaId: String? = null,
    val title: String = "",
    val subtitle: String = "",
    val artworkUri: Uri? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isLive: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val error: String? = null,
    /** When the sleep timer pauses playback (epoch ms), or 0 when it is off. */
    val sleepEndsAt: Long = 0,
)

/** Connects the UI to [PlaybackService] through a MediaController. */
class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val controllerFuture = MediaController.Builder(
        app,
        SessionToken(app, ComponentName(app, PlaybackService::class.java)),
    ).setListener(object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()
    }).buildAsync()

    private var controller: MediaController? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
        override fun onPlayerError(error: PlaybackException) {
            _state.value = _state.value.copy(error = describe(error))
            refresh()
        }
    }

    init {
        viewModelScope.launch {
            val c = controllerFuture.await()
            controller = c
            c.addListener(listener)
            refresh()
            // Keep the progress bar moving while audio plays.
            while (isActive) {
                if (c.isPlaying) refresh()
                delay(500)
            }
        }
    }

    // Podcast speed is remembered while radio always plays at normal speed.
    private var podcastSpeed = 1f

    fun play(item: MediaItem, startPositionMs: Long = 0) {
        val c = controller ?: return
        _state.value = _state.value.copy(error = null)
        if (c.currentMediaItem?.mediaId == item.mediaId && c.playerError == null) {
            if (!c.isPlaying) c.play()
            return
        }
        c.setPlaybackSpeed(if (Media.isLive(item)) 1f else podcastSpeed)
        // Live streams start at the live edge; episodes where the listener left off.
        if (startPositionMs > 0) c.setMediaItem(item, startPositionMs) else c.setMediaItem(item)
        c.prepare()
        c.play()
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare() // retry after an error
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
        }
    }

    fun seekBack() = controller?.seekBack() ?: Unit
    fun seekForward() = controller?.seekForward() ?: Unit
    fun seekTo(positionMs: Long) = controller?.seekTo(positionMs) ?: Unit

    fun cycleSpeed() {
        val c = controller ?: return
        val speeds = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.75f)
        val next = speeds[(speeds.indexOf(c.playbackParameters.speed) + 1).mod(speeds.size)]
        podcastSpeed = next
        c.setPlaybackSpeed(next)
    }

    fun setSleepTimer(minutes: Int) {
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.ACTION_SLEEP_TIMER, Bundle.EMPTY),
            Bundle().apply { putInt(PlaybackService.ARG_MINUTES, minutes) },
        )
    }

    fun stop() {
        controller?.run {
            stop()
            clearMediaItems()
        }
    }

    private fun refresh() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val meta = c.mediaMetadata
        val live = Media.isLive(item) || c.isCurrentMediaItemLive
        _state.value = _state.value.copy(
            hasMedia = item != null,
            mediaId = item?.mediaId,
            title = meta.title?.toString() ?: meta.station?.toString() ?: "",
            subtitle = meta.artist?.toString() ?: meta.albumTitle?.toString() ?: "",
            artworkUri = meta.artworkUri,
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            isLive = live,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0,
            speed = c.playbackParameters.speed,
            sleepEndsAt = c.sessionExtras.getLong(PlaybackService.EXTRA_SLEEP_ENDS_AT, 0L),
            error = when {
                c.sessionExtras.getBoolean(PlaybackService.EXTRA_RECONNECTING, false) -> "Connection lost. Reconnecting…"
                c.playerError == null -> null
                else -> describe(c.playerError!!)
            },
        )
    }

    private fun describe(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        -> "No connection. Check your internet and try again."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        -> "This stream is not available right now."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        -> "This stream uses a format that can't be played."
        else -> "Playback error: ${error.errorCodeName}"
    }

    override fun onCleared() {
        controller?.removeListener(listener)
        MediaController.releaseFuture(controllerFuture)
    }
}
