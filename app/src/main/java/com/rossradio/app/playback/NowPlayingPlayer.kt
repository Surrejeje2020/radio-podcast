package com.rossradio.app.playback

import androidx.media3.common.AudioAttributes
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup

/**
 * Many stations send what is on air (song, programme) inside the stream: ICY
 * "StreamTitle" for Shoutcast/Icecast streams, ID3 tags for HLS. The player
 * itself keeps the station's own name and description in its metadata and drops
 * that text, so this reads it from the stream and shows it under the station's
 * name, in the app, the notification and Android Auto. Episodes pass through.
 */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class NowPlayingPlayer(player: Player) : ForwardingPlayer(player) {

    private val wrappers = HashMap<Player.Listener, Player.Listener>()

    /** What the station says is on air now, or null. */
    var onAir: String? = null
        private set

    /** Called with each new on-air text, for the song history. */
    var onAirListener: ((station: MediaItem, text: String) -> Unit)? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onMetadata(metadata: Metadata) {
                val item = currentMediaItem ?: return
                if (!Media.isLive(item)) return
                val text = readOnAir(metadata, item.mediaMetadata.title?.toString().orEmpty()) ?: return
                if (text != onAir) {
                    onAir = text
                    announce()
                    onAirListener?.invoke(item, text)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (onAir != null) {
                    onAir = null
                    announce()
                }
            }
        })
    }

    override fun getMediaMetadata(): MediaMetadata {
        val merged = super.getMediaMetadata()
        val item = currentMediaItem ?: return merged
        if (!Media.isLive(item)) return merged
        val own = item.mediaMetadata
        val text = onAir ?: return merged
        return merged.buildUpon()
            .setTitle(own.title)
            .setArtist(text)
            .setDisplayTitle(own.title)
            .build()
    }

    /** Tells everyone listening that the metadata changed. */
    private fun announce() {
        val metadata = mediaMetadata
        wrappers.keys.toList().forEach { runCatching { it.onMediaMetadataChanged(metadata) } }
    }

    override fun addListener(listener: Player.Listener) {
        val wrapper = Wrapper(listener)
        wrappers[listener] = wrapper
        super.addListener(wrapper)
    }

    override fun removeListener(listener: Player.Listener) {
        wrappers.remove(listener)?.let { super.removeListener(it) }
    }

    /**
     * Hands listeners the adjusted metadata instead of the player's own, and
     * passes every other event through unchanged. Each event is forwarded by
     * hand: Kotlin's "by" delegation skips Java default methods, which would
     * leave the session (and so the app's buttons and the notification)
     * without play/pause and state changes.
     */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    private inner class Wrapper(private val l: Player.Listener) : Player.Listener {
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) =
            l.onMediaMetadataChanged(this@NowPlayingPlayer.mediaMetadata)

        override fun onEvents(player: Player, events: Player.Events) = l.onEvents(player, events)
        override fun onTimelineChanged(timeline: Timeline, reason: Int) = l.onTimelineChanged(timeline, reason)
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = l.onMediaItemTransition(mediaItem, reason)
        override fun onTracksChanged(tracks: Tracks) = l.onTracksChanged(tracks)
        override fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) = l.onPlaylistMetadataChanged(mediaMetadata)
        override fun onIsLoadingChanged(isLoading: Boolean) = l.onIsLoadingChanged(isLoading)
        override fun onLoadingChanged(isLoading: Boolean) = l.onLoadingChanged(isLoading)
        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) = l.onAvailableCommandsChanged(availableCommands)
        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) = l.onTrackSelectionParametersChanged(parameters)
        override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) = l.onPlayerStateChanged(playWhenReady, playbackState)
        override fun onPlaybackStateChanged(playbackState: Int) = l.onPlaybackStateChanged(playbackState)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = l.onPlayWhenReadyChanged(playWhenReady, reason)
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) = l.onPlaybackSuppressionReasonChanged(playbackSuppressionReason)
        override fun onIsPlayingChanged(isPlaying: Boolean) = l.onIsPlayingChanged(isPlaying)
        override fun onRepeatModeChanged(repeatMode: Int) = l.onRepeatModeChanged(repeatMode)
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = l.onShuffleModeEnabledChanged(shuffleModeEnabled)
        override fun onPlayerError(error: PlaybackException) = l.onPlayerError(error)
        override fun onPlayerErrorChanged(error: PlaybackException?) = l.onPlayerErrorChanged(error)
        override fun onPositionDiscontinuity(reason: Int) = l.onPositionDiscontinuity(reason)
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) =
            l.onPositionDiscontinuity(oldPosition, newPosition, reason)
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = l.onPlaybackParametersChanged(playbackParameters)
        override fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) = l.onSeekBackIncrementChanged(seekBackIncrementMs)
        override fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) = l.onSeekForwardIncrementChanged(seekForwardIncrementMs)
        override fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) = l.onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs)
        override fun onAudioSessionIdChanged(audioSessionId: Int) = l.onAudioSessionIdChanged(audioSessionId)
        override fun onAudioAttributesChanged(audioAttributes: AudioAttributes) = l.onAudioAttributesChanged(audioAttributes)
        override fun onVolumeChanged(volume: Float) = l.onVolumeChanged(volume)
        override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = l.onSkipSilenceEnabledChanged(skipSilenceEnabled)
        override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) = l.onDeviceInfoChanged(deviceInfo)
        override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) = l.onDeviceVolumeChanged(volume, muted)
        override fun onVideoSizeChanged(videoSize: VideoSize) = l.onVideoSizeChanged(videoSize)
        override fun onSurfaceSizeChanged(width: Int, height: Int) = l.onSurfaceSizeChanged(width, height)
        override fun onRenderedFirstFrame() = l.onRenderedFirstFrame()
        override fun onCues(cues: MutableList<Cue>) = l.onCues(cues)
        override fun onCues(cueGroup: CueGroup) = l.onCues(cueGroup)
        override fun onMetadata(metadata: Metadata) = l.onMetadata(metadata)

        // Same identity as the wrapped listener, so the session's own checks still match.
        override fun equals(other: Any?) = other is Wrapper && other.l == l
        override fun hashCode() = l.hashCode()
    }

    /** "Artist – Title" from ICY or ID3 metadata; null for empty texts and placeholders. */
    private fun readOnAir(metadata: Metadata, station: String): String? {
        var icy: String? = null
        var title: String? = null
        var artist: String? = null
        for (i in 0 until metadata.length()) {
            when (val entry = metadata.get(i)) {
                is androidx.media3.extractor.metadata.icy.IcyInfo -> icy = entry.title
                is androidx.media3.extractor.metadata.id3.TextInformationFrame -> when (entry.id) {
                    "TIT2" -> title = entry.values.firstOrNull()
                    "TPE1" -> artist = entry.values.firstOrNull()
                }
            }
        }
        val text = (icy ?: listOfNotNull(artist?.trim()?.takeIf { it.isNotBlank() }, title?.trim()?.takeIf { it.isNotBlank() }).joinToString(" – "))
            .trim()
            .trim(' ', '-', '–', '|')
        // Skip empty texts, bare station names and placeholders without letters.
        if (text.isBlank() || text.none { it.isLetter() } || text.equals(station, ignoreCase = true)) return null
        return text
    }
}
