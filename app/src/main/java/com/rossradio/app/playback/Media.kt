package com.rossradio.app.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes

/** Builds the MediaItems the app plays: one helper for live radio, one for podcast episodes. */
object Media {

    fun radioStation(
        id: String,
        name: String,
        streamUrl: String,
        description: String? = null,
        artworkUrl: String? = null,
        isHls: Boolean = false,
    ): MediaItem = build(
        id = "$RADIO_PREFIX$id",
        url = streamUrl,
        mimeType = if (isHls) MimeTypes.APPLICATION_M3U8 else null,
        metadata = MediaMetadata.Builder()
            .setTitle(name)
            .setArtist(description)
            .setStation(name)
            .setArtworkUri(artworkUrl?.let(Uri::parse))
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build(),
    )

    fun podcastEpisode(
        id: String,
        title: String,
        podcastTitle: String,
        audioUrl: String,
        artworkUrl: String? = null,
    ): MediaItem = build(
        id = "$EPISODE_PREFIX$id",
        url = audioUrl,
        metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(podcastTitle)
            .setAlbumTitle(podcastTitle)
            .setArtworkUri(artworkUrl?.let(Uri::parse))
            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .build(),
    )

    fun isLive(item: MediaItem?): Boolean =
        item?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_RADIO_STATION

    // The stream URL also travels in requestMetadata: a MediaController does not
    // pass the playback URI to the service, so the service restores it from here.
    private fun build(id: String, url: String, metadata: MediaMetadata, mimeType: String? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri(url)
            .setMimeType(mimeType)
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setMediaUri(Uri.parse(url))
                    .setExtras(Bundle().apply { if (mimeType != null) putString(EXTRA_MIME, mimeType) })
                    .build(),
            )
            .setMediaMetadata(metadata)
            .build()

    /** Restores the playable URI on items that arrive from a controller without one. */
    fun resolve(item: MediaItem): MediaItem {
        if (item.localConfiguration != null) return item
        val uri = item.requestMetadata.mediaUri ?: return item
        return item.buildUpon()
            .setUri(uri)
            .setMimeType(item.requestMetadata.extras?.getString(EXTRA_MIME))
            .build()
    }

    const val RADIO_PREFIX = "radio:"
    const val EPISODE_PREFIX = "episode:"
    private const val EXTRA_MIME = "mime"
}
