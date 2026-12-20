package com.rossradio.app.data.podcast

import kotlinx.coroutines.withTimeoutOrNull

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
    val downloads: Downloads,
    private val otherDirectories: List<PodcastDirectory> = emptyList(),
    /** Whether new episodes of a podcast are announced (per-podcast setting). */
    private val announces: (feedUrl: String) -> Boolean = { true },
) {
    private val links = FeedLinkResolver(http)

    val subscriptions: Flow<List<PodcastEntity>> = dao.subscriptions()
    val inProgress: Flow<List<EpisodeWithPodcast>> = dao.inProgress()
    val latest: Flow<List<EpisodeWithPodcast>> = dao.latest()
    val played: Flow<List<EpisodeWithPodcast>> = dao.played()
    val downloaded: Flow<List<EpisodeWithPodcast>> = dao.downloads()

    suspend fun downloadedNow() = dao.downloadedNow()

    fun podcast(feedUrl: String): Flow<PodcastEntity?> = dao.podcast(feedUrl)
    fun episodes(feedUrl: String): Flow<List<EpisodeWithPodcast>> = dao.episodes(feedUrl)

    /** Episodes of followed podcasts whose title or notes contain [term]. */
    fun searchEpisodes(term: String): Flow<List<EpisodeWithPodcast>> {
        val escaped = term.trim().replace("%", "").replace("_", " ")
        return dao.searchEpisodes("%$escaped%")
    }

    suspend fun subscriptionsNow() = dao.subscriptionsNow()
    suspend fun episodesNow(feedUrl: String) = dao.episodesNow(feedUrl)
    suspend fun inProgressNow() = dao.inProgressNow()
    suspend fun latestNow() = dao.latestNow()
    suspend fun episode(id: String) = dao.episode(id)

    /**
     * "My news": for each podcast in [feeds], in order, its newest episode if it
     * is not played yet and came out in the last week. With [refreshFirst] the
     * feeds are checked for new episodes first (at most ~15 s).
     */
    suspend fun newsEpisodes(feeds: List<String>, refreshFirst: Boolean, timeoutMs: Long = 15_000): List<EpisodeWithPodcast> {
        if (refreshFirst && feeds.isNotEmpty()) {
            withTimeoutOrNull(timeoutMs) {
                coroutineScope { feeds.map { f -> async { runCatching { refresh(f) } } }.awaitAll() }
            }
        }
        val since = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        return feeds.mapNotNull { f ->
            dao.episodesNow(f, 1).firstOrNull()?.takeIf { !it.completed && it.publishedAt >= since }
        }
    }

    /**
     * Searches Apple's directory and the open ones together. Apple's results come
     * first; the others add podcasts Apple doesn't list. Fails only if all fail.
     */
    suspend fun search(term: String): List<PodcastSummary> = coroutineScope {
        val apple = async { runCatching { directory.search(term) } }
        val others = otherDirectories.map { d -> async { runCatching { d.search(term) } } }
        val appleResult = apple.await()
        val otherResults = others.awaitAll()
        if (appleResult.isFailure && otherResults.all { it.isFailure }) throw appleResult.exceptionOrNull()!!
        (appleResult.getOrDefault(emptyList()) + otherResults.flatMap { it.getOrDefault(emptyList()) })
            .distinctBy { normalizedFeed(it.feedUrl) }
    }

    /** A podcast from a pasted link: its RSS feed or a web page that points to it. */
    suspend fun fromLink(link: String): PodcastSummary = links.resolve(link)
    suspend fun top() = directory.top()

    /** Saves a directory result so its page can show the header before the feed loads. */
    suspend fun ensure(summary: PodcastSummary) {
        val existing = dao.podcastNow(summary.feedUrl)
        if (existing != null) {
            // Directory covers load reliably; some feeds point to images that don't.
            if (summary.artworkUrl != null && !isDirectoryArtwork(existing.artworkUrl) && !isCustomArtwork(existing.artworkUrl)) {
                dao.upsertPodcast(existing.copy(artworkUrl = summary.artworkUrl))
            }
            return
        }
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

    /**
     * Downloads the feed and stores the podcast and any new episodes.
     * Returns the new episodes as (podcast title, episode title).
     */
    suspend fun refresh(feedUrl: String, fallback: PodcastSummary? = null): List<Pair<String, String>> {
        val feed = withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(feedUrl).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                FeedParser.parse(r.body!!.byteStream())
            }
        }
        val existing = dao.podcastNow(feedUrl)
        val title = feed.title.ifBlank { fallback?.title ?: existing?.title ?: "Podcast" }
        // Prefer Apple's cover (always a plain HTTPS JPEG) over the feed's own image.
        val artwork = existing?.artworkUrl?.takeIf { isCustomArtwork(it) || isDirectoryArtwork(it) }
            ?: fallback?.artworkUrl
            ?: runCatching { directory.artworkFor(feedUrl, title) }.getOrNull()
            ?: feed.artworkUrl
            ?: existing?.artworkUrl
        dao.upsertPodcast(
            PodcastEntity(
                feedUrl = feedUrl,
                title = title,
                author = feed.author.ifBlank { fallback?.author ?: existing?.author ?: "" },
                artworkUrl = artwork,
                description = feed.description,
                subscribedAt = existing?.subscribedAt,
                lastRefreshedAt = System.currentTimeMillis(),
            ),
        )
        // An audiobook's chapters keep the book's order: chapter 1 is the oldest,
        // so the list reads 1, 2, 3… and "next episode" is the next chapter.
        val bookStart = if (isAudiobook(feedUrl)) (feed.episodes.minOfOrNull { it.publishedAt }?.takeIf { it > 0 } ?: System.currentTimeMillis()) else 0L
        val stored = feed.episodes.mapIndexed { index, e ->
                EpisodeEntity(
                    id = episodeId(feedUrl, e.guid),
                    feedUrl = feedUrl,
                    guid = e.guid,
                    title = e.title,
                    audioUrl = e.audioUrl,
                    mimeType = e.mimeType,
                    publishedAt = if (isAudiobook(feedUrl)) bookStart + index * 60_000L else e.publishedAt,
                    durationMs = e.durationMs,
                    description = e.description,
                    // An episode image equal to the feed's adds nothing and may not load.
                    artworkUrl = e.artworkUrl?.takeIf { it != feed.artworkUrl },
                    chaptersUrl = e.chaptersUrl,
                )
            }
        val rowIds = dao.insertEpisodes(stored)
        // Episodes saved before chapters were read get the address now.
        stored.filter { it.chaptersUrl != null }.forEach { dao.setChaptersUrl(it.id, it.chaptersUrl!!) }
        val podcastTitle = feed.title.ifBlank { existing?.title ?: "Podcast" }
        // A podcast seen for the first time has no "new" episodes, only a back catalogue.
        if (existing == null || existing.lastRefreshedAt == 0L) return emptyList()
        return stored.filterIndexed { i, _ -> rowIds.getOrNull(i)?.let { it != -1L } == true }
            .map { podcastTitle to it.title }
    }

    /** Refreshes subscribed feeds not checked in the last [maxAgeMs]. Errors are skipped. */
    suspend fun refreshSubscriptions(maxAgeMs: Long = 60 * 60 * 1000L): List<Pair<String, String>> = coroutineScope {
        val now = System.currentTimeMillis()
        val limit = Semaphore(4)
        dao.subscriptionsNow()
            .filter { now - it.lastRefreshedAt > maxAgeMs }
            .map { p ->
                async {
                    limit.withPermit {
                        val new = runCatching { refresh(p.feedUrl) }.getOrDefault(emptyList())
                        if (announces(p.feedUrl)) new else emptyList()
                    }
                }
            }
            .awaitAll()
            .flatten()
    }

    suspend fun setSubscribed(feedUrl: String, subscribed: Boolean) =
        dao.setSubscribed(feedUrl, if (subscribed) System.currentTimeMillis() else null)

    /** Marking an episode played also removes its download. */
    suspend fun setCompleted(episodeId: String, completed: Boolean) {
        dao.setCompleted(episodeId, completed)
        if (completed && !Downloads.isRecording(episodeId)) downloads.remove(episodeId)
    }

    /** Uses a picture the user chose as this podcast's cover, everywhere in the app. */
    suspend fun setCustomArtwork(feedUrl: String, file: java.io.File) {
        val p = dao.podcastNow(feedUrl) ?: return
        deleteCustomFile(p.artworkUrl)
        dao.upsertPodcast(p.copy(artworkUrl = android.net.Uri.fromFile(file).toString()))
    }

    /** Goes back to the podcast's own cover. */
    suspend fun clearCustomArtwork(feedUrl: String) {
        val p = dao.podcastNow(feedUrl) ?: return
        deleteCustomFile(p.artworkUrl)
        dao.upsertPodcast(p.copy(artworkUrl = null))
        runCatching { refresh(feedUrl) }
    }

    private fun deleteCustomFile(url: String?) {
        if (isCustomArtwork(url)) android.net.Uri.parse(url).path?.let { java.io.File(it).delete() }
    }

    /** Marks every episode of a podcast as played, removing their downloads. */
    suspend fun setAllCompleted(feedUrl: String) {
        dao.setAllCompleted(feedUrl)
        dao.downloadedIds(feedUrl).forEach { downloads.remove(it) }
    }

    suspend fun chaptersUrl(episodeId: String): String? = dao.chaptersUrl(episodeId)

    suspend fun download(episodeId: String) {
        downloads.markQueued(episodeId)
        downloads.enqueue(episodeId)
    }

    /** Called by the player. Near the end counts as finished, and the next play starts over. */
    suspend fun saveProgress(
        episodeId: String,
        positionMs: Long,
        durationMs: Long,
        ended: Boolean = false,
        stillPlaying: Boolean = false,
    ) {
        val finished = ended || (durationMs > 0 && positionMs >= durationMs - 30_000)
        dao.saveProgress(
            id = episodeId,
            positionMs = if (finished) 0 else positionMs,
            durationMs = durationMs,
            completed = finished,
            now = System.currentTimeMillis(),
        )
        // A finished episode's download goes, once it is no longer playing.
        if (finished && (ended || !stillPlaying) && !Downloads.isRecording(episodeId)) downloads.remove(episodeId)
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
    artworkUrl = coverFor(artworkUrl, podcastArtworkUrl),
)

/** Where to start: the saved position, unless the episode was finished. */
val EpisodeWithPodcast.resumePositionMs: Long
    get() = if (completed) 0 else positionMs

private fun isDirectoryArtwork(url: String?) = url != null && ("mzstatic.com" in url || "archive.org/services/img" in url || "librivox" in url)

/** Picture the user picked for a podcast, stored in the app's files. */
fun isCustomArtwork(url: String?) = url != null && url.startsWith("file:")

/** An episode's own picture, unless the user chose a cover for its podcast. */
fun coverFor(episodeArtwork: String?, podcastArtwork: String?): String? =
    if (isCustomArtwork(podcastArtwork)) podcastArtwork else episodeArtwork ?: podcastArtwork
