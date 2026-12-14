package com.rossradio.app.data.podcast

import androidx.media3.common.MediaItem
import com.rossradio.app.data.db.EpisodeEntity
import com.rossradio.app.data.db.EpisodeWithPodcast
import com.rossradio.app.data.db.PodcastDao
import com.rossradio.app.data.db.PodcastEntity
import com.rossradio.app.playback.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest

class PodcastRepository(
    private val http: OkHttpClient,
    private val directory: ITunesApi,
    private val dao: PodcastDao,
) {
    val subscriptions: Flow<List<PodcastEntity>> = dao.subscriptions()
    val inProgress: Flow<List<EpisodeWithPodcast>> = dao.inProgress()
    val latest: Flow<List<EpisodeWithPodcast>> = dao.latest()
    val played: Flow<List<EpisodeWithPodcast>> = dao.played()

    fun podcast(feedUrl: String): Flow<PodcastEntity?> = dao.podcast(feedUrl)
    fun episodes(feedUrl: String): Flow<List<EpisodeWithPodcast>> = dao.episodes(feedUrl)

    suspend fun subscriptionsNow() = dao.subscriptionsNow()
    suspend fun episodesNow(feedUrl: String) = dao.episodesNow(feedUrl)
    suspend fun inProgressNow() = dao.inProgressNow()
    suspend fun latestNow() = dao.latestNow()
    suspend fun episode(id: String) = dao.episode(id)

    suspend fun search(term: String) = directory.search(term)
    suspend fun top() = directory.top()

    /** Saves a directory result so its page can show the header before the feed loads. */
    suspend fun ensure(summary: PodcastSummary) {
        if (dao.podcastNow(summary.feedUrl) != null) return
        dao.upsertPodcast(
            PodcastEntity(
                feedUrl = summary.feedUrl,
                title = summary.title,
                author = summary.author,
                artworkUrl = summary.artworkUrl,
                description = "",
            ),
        )
    }

    suspend fun podcastNow(feedUrl: String) = dao.podcastNow(feedUrl)

    /** Downloads the feed and stores the podcast and any new episodes. */
    suspend fun refresh(feedUrl: String, fallback: PodcastSummary? = null) {
        val feed = withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(feedUrl).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                FeedParser.parse(r.body!!.byteStream())
            }
        }
        val existing = dao.podcastNow(feedUrl)
        dao.upsertPodcast(
            PodcastEntity(
                feedUrl = feedUrl,
                title = feed.title.ifBlank { fallback?.title ?: existing?.title ?: "Podcast" },
                author = feed.author.ifBlank { fallback?.author ?: existing?.author ?: "" },
                artworkUrl = feed.artworkUrl ?: fallback?.artworkUrl ?: existing?.artworkUrl,
                description = feed.description,
                subscribedAt = existing?.subscribedAt,
                lastRefreshedAt = System.currentTimeMillis(),
            ),
        )
        dao.insertEpisodes(
            feed.episodes.map { e ->
                EpisodeEntity(
                    id = episodeId(feedUrl, e.guid),
                    feedUrl = feedUrl,
                    guid = e.guid,
                    title = e.title,
                    audioUrl = e.audioUrl,
                    mimeType = e.mimeType,
                    publishedAt = e.publishedAt,
                    durationMs = e.durationMs,
                    description = e.description,
                    artworkUrl = e.artworkUrl,
                )
            },
        )
    }

    /** Refreshes subscribed feeds not checked in the last [maxAgeMs]. Errors are skipped. */
    suspend fun refreshSubscriptions(maxAgeMs: Long = 60 * 60 * 1000L) = coroutineScope {
        val now = System.currentTimeMillis()
        val limit = Semaphore(4)
        dao.subscriptionsNow()
            .filter { now - it.lastRefreshedAt > maxAgeMs }
            .map { p -> async { limit.withPermit { runCatching { refresh(p.feedUrl) } } } }
            .awaitAll()
        Unit
    }

    suspend fun setSubscribed(feedUrl: String, subscribed: Boolean) =
        dao.setSubscribed(feedUrl, if (subscribed) System.currentTimeMillis() else null)

    suspend fun setCompleted(episodeId: String, completed: Boolean) = dao.setCompleted(episodeId, completed)

    /** Called by the player. Near the end counts as finished, and the next play starts over. */
    suspend fun saveProgress(episodeId: String, positionMs: Long, durationMs: Long, ended: Boolean = false) {
        val finished = ended || (durationMs > 0 && positionMs >= durationMs - 30_000)
        dao.saveProgress(
            id = episodeId,
            positionMs = if (finished) 0 else positionMs,
            durationMs = durationMs,
            completed = finished,
            now = System.currentTimeMillis(),
        )
    }

    companion object {
        fun episodeId(feedUrl: String, guid: String): String {
            val digest = MessageDigest.getInstance("SHA-1").digest("$feedUrl|$guid".toByteArray())
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }
    }
}

fun EpisodeWithPodcast.toMediaItem(): MediaItem = Media.podcastEpisode(
    id = id,
    title = title,
    podcastTitle = podcastTitle,
    audioUrl = audioUrl,
    artworkUrl = artworkUrl ?: podcastArtworkUrl,
)

/** Where to start: the saved position, unless the episode was finished. */
val EpisodeWithPodcast.resumePositionMs: Long
    get() = if (completed) 0 else positionMs
