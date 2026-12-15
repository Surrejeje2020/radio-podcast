package com.rossradio.app.data.podcast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** A podcast found in a directory: enough to show it and open its feed. */
@Serializable
data class PodcastSummary(
    val feedUrl: String,
    val title: String,
    val author: String,
    val artworkUrl: String?,
    val genre: String,
)

@Serializable
private data class SearchResponse(val results: List<ITunesPodcast> = emptyList())

@Serializable
private data class ITunesPodcast(
    val collectionId: Long = 0,
    val collectionName: String = "",
    val artistName: String = "",
    val feedUrl: String? = null,
    val artworkUrl600: String? = null,
    val artworkUrl100: String? = null,
    val primaryGenreName: String = "",
)

@Serializable
private data class ChartResponse(val feed: ChartFeed = ChartFeed())

@Serializable
private data class ChartFeed(val results: List<ChartEntry> = emptyList())

@Serializable
private data class ChartEntry(val id: String = "")

/** Apple's free public podcast directory: search, and the top chart for a country. */
class ITunesApi(private val http: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    suspend fun search(term: String, country: String = "IT"): List<PodcastSummary> {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", term)
            .addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("country", country)
            .addQueryParameter("limit", "40")
            .build()
        return json.decodeFromString<SearchResponse>(get(url.toString())).results.mapNotNull { it.toSummary() }.distinctBy { it.feedUrl }
    }

    suspend fun top(country: String = "it", limit: Int = 30): List<PodcastSummary> {
        val chart = json.decodeFromString<ChartResponse>(
            get("https://rss.applemarketingtools.com/api/v2/$country/podcasts/top/$limit/podcasts.json"),
        )
        val ids = chart.feed.results.map { it.id }.filter { it.isNotBlank() }
        if (ids.isEmpty()) return emptyList()
        val url = "https://itunes.apple.com/lookup".toHttpUrl().newBuilder()
            .addQueryParameter("id", ids.joinToString(","))
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("country", country)
            .build()
        val byId = json.decodeFromString<SearchResponse>(get(url.toString())).results.associateBy { it.collectionId.toString() }
        return ids.mapNotNull { byId[it]?.toSummary() }.distinctBy { it.feedUrl }
    }

    /** Apple's cover for a feed, found by searching its title and matching the feed address. */
    suspend fun artworkFor(feedUrl: String, title: String): String? {
        val key = feedUrl.normalizedFeed()
        return search(title).firstOrNull { it.feedUrl.normalizedFeed() == key }?.artworkUrl
    }

    private fun String.normalizedFeed() = substringAfter("://").removePrefix("www.").trimEnd('/').lowercase()

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body!!.string()
        }
    }

    private fun ITunesPodcast.toSummary(): PodcastSummary? {
        val feed = feedUrl?.takeIf { it.startsWith("http") } ?: return null
        return PodcastSummary(
            feedUrl = feed,
            title = collectionName,
            author = artistName,
            artworkUrl = artworkUrl600 ?: artworkUrl100,
            genre = primaryGenreName,
        )
    }
}
