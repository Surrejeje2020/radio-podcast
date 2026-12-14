package com.rossradio.app.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

/** Builds the MediaItems the app plays: one helper for live radio, one for podcast episodes. */
object Media {

    fun radioStation(
        id: String,
        name: String,
        streamUrl: String,
        description: String? = null,
        artworkUrl: String? = null,
    ): MediaItem = build(
        id = "radio:$id",
        url = streamUrl,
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
        id = "episode:$id",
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
    private fun build(id: String, url: String, metadata: MediaMetadata): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri(url)
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(url)).build(),
            )
            .setMediaMetadata(metadata)
            .build()

    /** Restores the playable URI on items that arrive from a controller without one. */
    fun resolve(item: MediaItem): MediaItem {
        if (item.localConfiguration != null) return item
        val uri = item.requestMetadata.mediaUri ?: return item
        return item.buildUpon().setUri(uri).build()
    }
}
