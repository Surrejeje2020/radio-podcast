package com.rossradio.app.playback

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player

/**
 * Many stations send what is on air (song, programme) inside the stream. The
 * player puts it in the title, hiding the station's name. This keeps the
 * station as the title and shows what is on air underneath, in the app, the
 * notification and Android Auto. Episodes pass through unchanged.
 */
class NowPlayingPlayer(player: Player) : ForwardingPlayer(player) {

    private val wrappers = HashMap<Player.Listener, Player.Listener>()

    override fun getMediaMetadata(): MediaMetadata {
        val merged = super.getMediaMetadata()
        val item = currentMediaItem ?: return merged
        if (!Media.isLive(item)) return merged
        val own = item.mediaMetadata
        val onAir = onAir(own, merged) ?: return merged.buildUpon()
            .setTitle(own.title)
            .setArtist(own.artist)
            .build()
        return merged.buildUpon()
            .setTitle(own.title)
            .setArtist(onAir)
            .setDisplayTitle(own.title)
            .build()
    }

    override fun addListener(listener: Player.Listener) {
        val wrapper = Wrapper(listener)
        wrappers[listener] = wrapper
        super.addListener(wrapper)
    }

    override fun removeListener(listener: Player.Listener) {
        wrappers.remove(listener)?.let { super.removeListener(it) }
    }

    /** Hands listeners the adjusted metadata instead of the player's own. */
    private inner class Wrapper(private val listener: Player.Listener) : Player.Listener by listener {
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            listener.onMediaMetadataChanged(this@NowPlayingPlayer.mediaMetadata)
        }
    }

    private fun onAir(own: MediaMetadata, merged: MediaMetadata): String? {
        val station = own.title?.toString().orEmpty()
        val title = merged.title?.toString()?.trim().orEmpty().takeIf { it != station }
        val artist = merged.artist?.toString()?.trim().orEmpty().takeIf { it != own.artist?.toString() }
        val text = listOfNotNull(artist?.takeIf { it.isNotBlank() }, title?.takeIf { it.isNotBlank() })
            .joinToString(" – ")
            .trim(' ', '-', '–', '|')
        // Skip empty texts, bare station names and placeholders without letters.
        if (text.isBlank() || text.none { it.isLetter() } || text.equals(station, ignoreCase = true)) return null
        return text
    }
}
