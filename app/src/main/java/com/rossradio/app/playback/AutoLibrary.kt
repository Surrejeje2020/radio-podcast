package com.rossradio.app.playback

import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.data.db.PodcastEntity
import com.rossradio.app.data.podcast.resumePositionMs
import com.rossradio.app.data.podcast.toMediaItem
import com.rossradio.app.data.radio.Station

/**
 * What Android Auto (and other media browsers) can browse, search and play.
 *
 * root
 *  ├─ Stations   favourite and recent stations (Italian top stations when empty)
 *  ├─ Podcasts   followed podcasts → their episodes
 *  ├─ Continue   episodes in progress
 *  └─ New        latest episodes of followed podcasts
 */
class AutoLibrary(private val app: RossRadioApplication) {

    private val radio get() = app.radio
    private val podcasts get() = app.podcasts

    fun rootItem(): MediaItem = folder(ROOT_ID, "RossRadio", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)

    /** Hints for the car: grids for stations and podcasts, lists for episodes; search on. */
    fun rootExtras(): Bundle = Bundle().apply {
        putBoolean(CONTENT_STYLE_SUPPORTED, true)
        putInt(CONTENT_STYLE_BROWSABLE_HINT, STYLE_GRID)
        putInt(CONTENT_STYLE_PLAYABLE_HINT, STYLE_LIST)
        putBoolean(SEARCH_SUPPORTED, true)
    }

    suspend fun children(parentId: String): List<MediaItem> = when {
        parentId == ROOT_ID -> listOf(
            folder(TAB_STATIONS, "Stations", MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS, playableStyle = STYLE_GRID),
            folder(TAB_PODCASTS, "Podcasts", MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS),
            folder(TAB_CONTINUE, "Continue", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
            folder(TAB_LATEST, "New", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
        )
        parentId == TAB_STATIONS -> stations().map { it.toAutoItem() }
        parentId == TAB_PODCASTS -> {
            val downloads = podcasts.downloadedNow()
            val folder = if (downloads.isEmpty()) emptyList() else listOf(folder(FOLDER_DOWNLOADS, "Downloaded episodes", MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS))
            folder + podcasts.subscriptionsNow().map { it.toAutoItem() }
        }
        parentId == FOLDER_DOWNLOADS -> podcasts.downloadedNow().map { it.toAutoItem(showPodcast = true) }
        parentId == TAB_CONTINUE -> podcasts.inProgressNow().map { it.toAutoItem(showPodcast = true) }
        parentId == TAB_LATEST -> listOfNotNull(newsItem()) + podcasts.latestNow().map { it.toAutoItem(showPodcast = true) }
        parentId.startsWith(PODCAST_PREFIX) ->
            podcasts.episodesNow(parentId.removePrefix(PODCAST_PREFIX)).map { it.toAutoItem(showPodcast = false) }
        else -> emptyList()
    }

    suspend fun item(mediaId: String): MediaItem? = when {
        mediaId == ROOT_ID -> rootItem()
        mediaId == NEWS_ID -> newsItem()
        mediaId.startsWith(Media.RADIO_PREFIX) -> radio.get(mediaId.removePrefix(Media.RADIO_PREFIX))?.toAutoItem()
        mediaId.startsWith(Media.EPISODE_PREFIX) ->
            podcasts.episode(mediaId.removePrefix(Media.EPISODE_PREFIX))?.toAutoItem(showPodcast = true)
        mediaId.startsWith(PODCAST_PREFIX) -> podcasts.podcastNow(mediaId.removePrefix(PODCAST_PREFIX))?.toAutoItem()
        else -> children(ROOT_ID).firstOrNull { it.mediaId == mediaId }
    }

    /** Search from the car's keyboard: followed podcasts and stations by name. */
    suspend fun search(query: String): List<MediaItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val followed = podcasts.subscriptionsNow().filter { it.title.contains(q, ignoreCase = true) }.map { it.toAutoItem() }
        val saved = (radio.favoritesNow() + radio.recentNow()).filter { it.name.contains(q, ignoreCase = true) }
        val online = runCatching { radio.search(name = q, countryCode = null, tag = null) }.getOrDefault(emptyList())
        val stations = (saved + online).distinctBy { it.uuid }.take(20).map { it.toAutoItem() }
        return followed + stations
    }

    /**
     * Turns what a controller asked to play into playable items. The app sends
     * full items; Android Auto sends only ids, and voice sends a search query.
     * [onStationPlayed] records a station in "Recently played".
     */
    suspend fun resolve(
        requested: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
        onStationPlayed: (Station) -> Unit,
    ): MediaItemsWithStartPosition {
        // Voice: "Hey Google, play <something> on RossRadio".
        val voice = requested.singleOrNull()?.takeIf { it.mediaId.isEmpty() || it.requestMetadata.searchQuery != null }
        if (voice != null) {
            return playFromSearch(voice.requestMetadata.searchQuery.orEmpty(), onStationPlayed)
        }

        // "My news": the chosen podcasts' newest episodes, one after the other.
        if (requested.singleOrNull()?.mediaId == NEWS_ID) return news()

        var position = startPositionMs
        val items = requested.mapIndexedNotNull { index, item ->
            when {
                item.localConfiguration != null || item.requestMetadata.mediaUri != null -> Media.resolve(item)
                item.mediaId.startsWith(Media.RADIO_PREFIX) ->
                    radio.get(item.mediaId.removePrefix(Media.RADIO_PREFIX))?.also(onStationPlayed)?.toMediaItem()
                item.mediaId.startsWith(Media.EPISODE_PREFIX) -> {
                    val episode = podcasts.episode(item.mediaId.removePrefix(Media.EPISODE_PREFIX))
                    if (episode != null && index == startIndex && startPositionMs == C.TIME_UNSET) {
                        position = episode.resumePositionMs.takeIf { it > 0 } ?: C.TIME_UNSET
                    }
                    episode?.toMediaItem()
                }
                else -> null
            }
        }
        return MediaItemsWithStartPosition(
            items.map { withLocalFile(it) },
            startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
            position,
        )
    }

    /** Plays a downloaded episode from the phone instead of the internet. */
    private suspend fun withLocalFile(item: MediaItem): MediaItem {
        if (!item.mediaId.startsWith(Media.EPISODE_PREFIX)) return item
        val file = app.downloads.fileFor(item.mediaId.removePrefix(Media.EPISODE_PREFIX)) ?: return item
        return item.buildUpon().setUri(android.net.Uri.fromFile(file)).setMimeType(null).build()
    }

    private suspend fun playFromSearch(query: String, onStationPlayed: (Station) -> Unit): MediaItemsWithStartPosition {
        val q = query.trim()
        // "Play RossRadio" with no name: carry on with what was last heard.
        if (q.isEmpty()) {
            podcasts.inProgressNow().firstOrNull()?.let { return it.asStart() }
            (radio.recentNow() + radio.favoritesNow()).firstOrNull()?.let { return it.asStart(onStationPlayed) }
            return MediaItemsWithStartPosition(emptyList(), 0, C.TIME_UNSET)
        }
        if (q.equals("news", true) || q.equals("my news", true) || q.contains("notiziario", true)) {
            news().takeIf { it.mediaItems.isNotEmpty() }?.let { return it }
        }
        (radio.favoritesNow() + radio.recentNow()).firstOrNull { it.name.contains(q, ignoreCase = true) }
            ?.let { return it.asStart(onStationPlayed) }
        podcasts.subscriptionsNow().firstOrNull { it.title.contains(q, ignoreCase = true) }?.let { podcast ->
            val episodes = podcasts.episodesNow(podcast.feedUrl)
            (episodes.firstOrNull { !it.completed } ?: episodes.firstOrNull())?.let { return it.asStart() }
        }
        val online = runCatching { radio.search(name = q, countryCode = null, tag = null) }.getOrDefault(emptyList())
        online.firstOrNull()?.let { return it.asStart(onStationPlayed) }
        return MediaItemsWithStartPosition(emptyList(), 0, C.TIME_UNSET)
    }

    private fun newsItem(): MediaItem? {
        if (app.settings.newsFeeds.value.isEmpty()) return null
        return MediaItem.Builder()
            .setMediaId(NEWS_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("▶ My news")
                    .setSubtitle("Latest episodes of your news podcasts")
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                    .build(),
            )
            .build()
    }

    private suspend fun news(): MediaItemsWithStartPosition {
        val episodes = podcasts.newsEpisodes(app.settings.newsFeeds.value, refreshFirst = true)
        val first = episodes.firstOrNull() ?: return MediaItemsWithStartPosition(emptyList(), 0, C.TIME_UNSET)
        return MediaItemsWithStartPosition(
            episodes.map { withLocalFile(it.toMediaItem()) },
            0,
            first.resumePositionMs.takeIf { it > 0 } ?: C.TIME_UNSET,
        )
    }

    private suspend fun stations(): List<Station> {
        val saved = (radio.favoritesNow() + radio.recentNow()).distinctBy { it.uuid }
        if (saved.isNotEmpty()) return saved
        return runCatching { radio.search(name = null, countryCode = "IT", tag = null).take(20) }.getOrDefault(emptyList())
    }

    private suspend fun EpisodeWithPodcast.asStart() =
        MediaItemsWithStartPosition(listOf(withLocalFile(toMediaItem())), 0, resumePositionMs.takeIf { it > 0 } ?: C.TIME_UNSET)

    private fun Station.asStart(onStationPlayed: (Station) -> Unit): MediaItemsWithStartPosition {
        onStationPlayed(this)
        return MediaItemsWithStartPosition(listOf(toMediaItem()), 0, C.TIME_UNSET)
    }

    // Browse items: same ids as in the app, artwork through ArtworkProvider.

    private fun Station.toAutoItem(): MediaItem {
        val base = toMediaItem()
        return base.buildUpon()
            .setMediaMetadata(
                base.mediaMetadata.buildUpon()
                    .setArtist(details.ifBlank { tags.take(2).joinToString(", ") })
                    .setArtworkUri(ArtworkProvider.uriFor(com.rossradio.app.data.covers.StationCovers.get(uuid) ?: faviconUrl))
                    .build(),
            )
            .build()
    }

    private fun EpisodeWithPodcast.toAutoItem(showPodcast: Boolean): MediaItem {
        val base = toMediaItem()
        val status = when {
            completed -> STATUS_PLAYED
            positionMs > 0 -> STATUS_PARTIAL
            else -> STATUS_NOT_PLAYED
        }
        val extras = Bundle().apply {
            putInt(EXTRA_PLAYBACK_STATUS, status)
            if (status == STATUS_PARTIAL && durationMs > 0) {
                putDouble(EXTRA_COMPLETION, (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0))
            }
        }
        return base.buildUpon()
            .setMediaMetadata(
                base.mediaMetadata.buildUpon()
                    .setArtist(if (showPodcast) podcastTitle else formatSubtitle())
                    .setArtworkUri(ArtworkProvider.uriFor(com.rossradio.app.data.podcast.coverFor(artworkUrl, podcastArtworkUrl)))
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    private fun EpisodeWithPodcast.formatSubtitle(): String =
        listOfNotNull(
            com.rossradio.app.ui.podcast.formatDate(publishedAt),
            durationMs.takeIf { it > 0 }?.let { com.rossradio.app.ui.podcast.formatMinutes(it) },
        ).joinToString(" · ")

    private fun PodcastEntity.toAutoItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(PODCAST_PREFIX + feedUrl)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(author)
                    .setArtworkUri(ArtworkProvider.uriFor(artworkUrl))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST)
                    .setExtras(Bundle().apply { putInt(CONTENT_STYLE_PLAYABLE_HINT, STYLE_LIST) })
                    .build(),
            )
            .build()

    private fun folder(id: String, title: String, type: Int, playableStyle: Int = STYLE_LIST): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(type)
                    .setExtras(Bundle().apply { putInt(CONTENT_STYLE_PLAYABLE_HINT, playableStyle) })
                    .build(),
            )
            .build()

    companion object {
        const val ROOT_ID = "root"
        const val NEWS_ID = "news:mine"
        private const val TAB_STATIONS = "tab:stations"
        private const val TAB_PODCASTS = "tab:podcasts"
        private const val TAB_CONTINUE = "tab:continue"
        private const val TAB_LATEST = "tab:latest"
        private const val PODCAST_PREFIX = "podcast:"
        private const val FOLDER_DOWNLOADS = "folder:downloads"

        // Keys Android Auto reads (from androidx.media's MediaConstants).
        private const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        private const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
        private const val STYLE_LIST = 1
        private const val STYLE_GRID = 2
        private const val EXTRA_PLAYBACK_STATUS = "android.media.extra.PLAYBACK_STATUS"
        private const val EXTRA_COMPLETION = "androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE"
        private const val STATUS_NOT_PLAYED = 0
        private const val STATUS_PARTIAL = 1
        private const val STATUS_PLAYED = 2
    }
}
