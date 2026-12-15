package com.rossradio.app.ui.player

import com.rossradio.app.playback.Chapter
import com.rossradio.app.playback.Chapters
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.podcast.resumePositionMs
import com.rossradio.app.data.podcast.toMediaItem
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
    /** Live radio: how far behind what is on air (after a pause), in ms. */
    val behindLiveMs: Long = 0,
    val isBuffering: Boolean = false,
    val isLive: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val error: String? = null,
    /** When the sleep timer pauses playback (epoch ms), Long.MAX_VALUE at the end of the episode, or 0 when off. */
    val sleepEndsAt: Long = 0,
    /** Episodes waiting after the current one. */
    val upNext: List<QueueEntry> = emptyList(),
    val skipSilence: Boolean = false,
    val evenVolume: Boolean = false,
    /** The episode's chapters, when it has any. */
    val chapters: List<Chapter> = emptyList(),
)

/** One queued item, with its position in the player's list. */
data class QueueEntry(val index: Int, val mediaId: String, val title: String, val subtitle: String, val artworkUri: Uri?)

/** Connects the UI to [PlaybackService] through a MediaController. */
class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val controllerListener = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()

        // The player service was closed (e.g. by the system): connect again, so the
        // buttons keep working instead of talking to a player that is gone.
        override fun onDisconnected(controller: MediaController) {
            if (this@PlayerViewModel.controller !== controller) return
            this@PlayerViewModel.controller = null
            viewModelScope.launch {
                delay(300)
                runCatching { connect() }
            }
        }
    }

    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private suspend fun connect(): MediaController {
        val app = getApplication<Application>()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future
        val c = future.await()
        controller = c
        c.addListener(listener)
        refresh()
        return c
    }

    /** Playing, or about to (connecting): the button shows pause. */
    private fun wantsToPlay(c: Player): Boolean =
        c.playWhenReady && c.playbackState != Player.STATE_IDLE && c.playbackState != Player.STATE_ENDED

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
        override fun onPlayerError(error: PlaybackException) {
            _state.value = _state.value.copy(error = describe(error))
            refresh()
        }
    }

    private val ready = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** Suspends until the player service is connected. */
    suspend fun awaitReady() = ready.await()

    init {
        viewModelScope.launch {
            val c = connect()
            restoreQueue(c)
            refresh()
            ready.complete(Unit)
            // Keep the progress bar moving while audio plays.
            while (isActive) {
                if (controller?.isPlaying == true || _state.value.isLive) refresh()
                delay(500)
            }
        }
    }


    fun play(item: MediaItem, startPositionMs: Long = 0) {
        val c = controller ?: return
        _state.value = _state.value.copy(error = null)
        if (c.currentMediaItem?.mediaId == item.mediaId && c.playerError == null) {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (!c.isPlaying) c.play()
            return
        }
        // The new item replaces the current one; the queue after it stays.
        val upcoming = upcomingItems(c).filter { it.mediaId != item.mediaId }
        // Live streams start at the live edge; episodes where the listener left off.
        c.setMediaItems(listOf(item) + upcoming, 0, if (startPositionMs > 0) startPositionMs else C.TIME_UNSET)
        c.prepare()
        c.play()
    }

    /** Puts [item] right after what is playing (or loads it, paused, when nothing is). */
    fun playNext(item: MediaItem) = enqueue(item, next = true)

    /** Puts [item] at the end of the queue (or loads it, paused, when nothing is). */
    fun addToQueue(item: MediaItem) = enqueue(item, next = false)

    private fun enqueue(item: MediaItem, next: Boolean) {
        val c = controller ?: return
        if (c.currentMediaItem?.mediaId == item.mediaId) return
        if (c.mediaItemCount == 0) {
            c.setMediaItem(item)
            return
        }
        // Already queued: move it instead of adding it twice.
        (c.currentMediaItemIndex + 1 until c.mediaItemCount)
            .firstOrNull { c.getMediaItemAt(it).mediaId == item.mediaId }
            ?.let { c.removeMediaItem(it) }
        if (next) c.addMediaItem(c.currentMediaItemIndex + 1, item) else c.addMediaItem(item)
    }

    /** Plays a queued item now. */
    fun skipTo(index: Int) {
        val c = controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        c.seekToDefaultPosition(index)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    fun removeFromQueue(index: Int) {
        val c = controller ?: return
        if (index > c.currentMediaItemIndex && index < c.mediaItemCount) c.removeMediaItem(index)
    }

    fun moveUp(index: Int) {
        val c = controller ?: return
        if (index - 1 > c.currentMediaItemIndex && index < c.mediaItemCount) c.moveMediaItem(index, index - 1)
    }

    fun clearQueue() {
        val c = controller ?: return
        if (c.currentMediaItemIndex + 1 < c.mediaItemCount) c.removeMediaItems(c.currentMediaItemIndex + 1, c.mediaItemCount)
    }

    private fun upcomingItems(c: MediaController): List<MediaItem> =
        (c.currentMediaItemIndex + 1 until c.mediaItemCount).map { c.getMediaItemAt(it) }

    /** After a restart the player is empty: put the saved queue back, paused, ready to continue. */
    private suspend fun restoreQueue(c: MediaController) {
        if (c.mediaItemCount > 0) return
        val prefs = getApplication<Application>().getSharedPreferences("rossradio", android.content.Context.MODE_PRIVATE)
        val ids = prefs.getString(PlaybackService.PREF_QUEUE, null).orEmpty().lines().filter { it.isNotBlank() }
        if (ids.isEmpty()) return
        val repo = (getApplication<Application>() as RossRadioApplication).podcasts
        val episodes = ids.mapNotNull { runCatching { repo.episode(it.removePrefix(Media.EPISODE_PREFIX)) }.getOrNull() }
            .filterNot { it.completed }
        if (episodes.isEmpty() || c.mediaItemCount > 0) return
        c.setMediaItems(episodes.map { it.toMediaItem() }, 0, episodes.first().resumePositionMs.takeIf { it > 0 } ?: C.TIME_UNSET)
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (wantsToPlay(c)) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare() // retry after an error
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
        }
    }

    /** Back to what is on air now, after a pause on live radio. */
    fun goLive() {
        controller?.sendCustomCommand(SessionCommand(PlaybackService.ACTION_GO_LIVE, Bundle.EMPTY), Bundle.EMPTY)
    }

    fun seekBack() = controller?.seekBack() ?: Unit
    fun seekForward() = controller?.seekForward() ?: Unit
    fun seekTo(positionMs: Long) = controller?.seekTo(positionMs) ?: Unit

    fun cycleSpeed() {
        val c = controller ?: return
        val speeds = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.75f)
        val next = speeds[(speeds.indexOf(c.playbackParameters.speed) + 1).mod(speeds.size)]
        c.setPlaybackSpeed(next)
    }

    fun setSkipSilence(enabled: Boolean) = sendOption(PlaybackService.PREF_SKIP_SILENCE, enabled)

    fun setEvenVolume(enabled: Boolean) = sendOption(PlaybackService.PREF_EVEN_VOLUME, enabled)

    private fun sendOption(key: String, value: Boolean) {
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.ACTION_OPTIONS, Bundle.EMPTY),
            Bundle().apply { putBoolean(key, value) },
        )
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
            isPlaying = wantsToPlay(c),
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            isLive = live,
            behindLiveMs = if (live) c.totalBufferedDuration.coerceAtLeast(0) else 0,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0,
            speed = c.playbackParameters.speed,
            sleepEndsAt = c.sessionExtras.getLong(PlaybackService.EXTRA_SLEEP_ENDS_AT, 0L),
            skipSilence = c.sessionExtras.getBoolean(PlaybackService.EXTRA_SKIP_SILENCE, false),
            evenVolume = c.sessionExtras.getBoolean(PlaybackService.EXTRA_EVEN_VOLUME, false),
            chapters = Chapters.fromBundle(c.sessionExtras),
            upNext = (c.currentMediaItemIndex + 1 until c.mediaItemCount).map { i ->
                val it = c.getMediaItemAt(i)
                QueueEntry(
                    index = i,
                    mediaId = it.mediaId,
                    title = it.mediaMetadata.title?.toString().orEmpty(),
                    subtitle = it.mediaMetadata.artist?.toString() ?: it.mediaMetadata.albumTitle?.toString().orEmpty(),
                    artworkUri = it.mediaMetadata.artworkUri,
                )
            },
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
        controllerFuture?.let { MediaController.releaseFuture(it) }
    }
}
