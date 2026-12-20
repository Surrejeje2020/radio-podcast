package com.rossradio.app.data.podcast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A podcast directory that can be searched alongside Apple's. */
interface PodcastDirectory {
    suspend fun search(term: String): List<PodcastSummary>
}

internal val lenientJson = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }

/** Address of a feed without scheme, "www." and trailing slash, to spot the same feed listed twice. */
fun normalizedFeed(url: String) = url.substringAfter("://").removePrefix("www.").trimEnd('/').lowercase()

internal suspend fun OkHttpClient.getText(url: String): String = withContext(Dispatchers.IO) {
    newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
        r.body!!.string()
    }
}

/** fyyd.de: a free, open podcast index with many European podcasts. */
class FyydApi(http: OkHttpClient) : PodcastDirectory {
    private val client = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    @Serializable
    private data class Response(val data: List<Item>? = null)

    @Serializable
    private data class Item(
        val title: String? = null,
        val author: String? = null,
        val xmlURL: String? = null,
        val imgURL: String? = null,
        val layoutImageURL: String? = null,
    )

    override suspend fun search(term: String): List<PodcastSummary> {
        val url = "https://api.fyyd.de/0.2/search/podcast".toHttpUrl().newBuilder()
            .addQueryParameter("term", term)
            .addQueryParameter("count", "25")
            .build()
        return lenientJson.decodeFromString<Response>(client.getText(url.toString())).data.orEmpty().mapNotNull {
            val feed = it.xmlURL?.takeIf { u -> u.startsWith("http") } ?: return@mapNotNull null
            PodcastSummary(
                feedUrl = feed,
                title = it.title.orEmpty().ifBlank { return@mapNotNull null },
                author = it.author.orEmpty(),
                artworkUrl = it.layoutImageURL ?: it.imgURL,
                genre = "",
            )
        }
    }
}

/** gpodder.net: the community directory used by many open-source podcast apps. */
class GpodderApi(http: OkHttpClient) : PodcastDirectory {
    private val client = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()

    @Serializable
    private data class Item(
        val url: String? = null,
        val title: String? = null,
        val author: String? = null,
        val logo_url: String? = null,
        val scaled_logo_url: String? = null,
    )

    override suspend fun search(term: String): List<PodcastSummary> {
        val url = "https://gpodder.net/search.json".toHttpUrl().newBuilder()
            .addQueryParameter("q", term)
            .build()
        return lenientJson.decodeFromString<List<Item>>(client.getText(url.toString())).take(25).mapNotNull {
            val feed = it.url?.takeIf { u -> u.startsWith("http") } ?: return@mapNotNull null
            PodcastSummary(
                feedUrl = feed,
                title = it.title.orEmpty().ifBlank { return@mapNotNull null },
                author = it.author.orEmpty(),
                artworkUrl = it.scaled_logo_url ?: it.logo_url,
                genre = "",
            )
        }
    }
}

/**
 * podcastindex.org: the largest open index. Needs the user's own free key and
 * secret, entered in Settings; without them it returns nothing.
 */
class PodcastIndexApi(http: OkHttpClient, private val credentials: () -> Pair<String, String>) : PodcastDirectory {
    private val client = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    @Serializable
    private data class Response(val feeds: List<Feed> = emptyList())

    @Serializable
    private data class Feed(
        val title: String? = null,
        val url: String? = null,
        val author: String? = null,
        val artwork: String? = null,
        val image: String? = null,
    )

    val isConfigured: Boolean get() = credentials().let { (k, s) -> k.isNotBlank() && s.isNotBlank() }

    override suspend fun search(term: String): List<PodcastSummary> {
        val (key, secret) = credentials()
        if (key.isBlank() || secret.isBlank()) return emptyList()
        val url = "https://api.podcastindex.org/api/1.0/search/byterm".toHttpUrl().newBuilder()
            .addQueryParameter("q", term)
            .addQueryParameter("max", "30")
            .build()
        val date = (System.currentTimeMillis() / 1000).toString()
        val auth = MessageDigest.getInstance("SHA-1").digest((key + secret + date).toByteArray())
            .joinToString("") { "%02x".format(it) }
        val body = withContext(Dispatchers.IO) {
            client.newCall(
                Request.Builder().url(url)
                    .header("X-Auth-Key", key)
                    .header("X-Auth-Date", date)
                    .header("Authorization", auth)
                    .build(),
            ).execute().use { r ->
                if (!r.isSuccessful) throw IOException("Podcast Index HTTP ${r.code}")
                r.body!!.string()
            }
        }
        return lenientJson.decodeFromString<Response>(body).feeds.mapNotNull {
            val feed = it.url?.takeIf { u -> u.startsWith("http") } ?: return@mapNotNull null
            PodcastSummary(
                feedUrl = feed,
                title = it.title.orEmpty().ifBlank { return@mapNotNull null },
                author = it.author.orEmpty(),
                artworkUrl = (it.artwork ?: it.image)?.takeIf { a -> a.startsWith("http") },
                genre = "",
            )
        }
    }
}

/**
 * Turns a pasted link into a podcast: either the feed itself, or a web page
 * that announces its feed with <link rel="alternate" type="application/rss+xml">.
 */
class FeedLinkResolver(http: OkHttpClient) {
    private val client = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    suspend fun resolve(link: String): PodcastSummary {
        val start = link.trim().let { if (it.contains("://")) it else "https://$it" }
        val (finalUrl, body) = fetch(start)
        parseFeed(finalUrl, body)?.let { return it }
        val html = String(body, Charsets.UTF_8)
        val feedHref = FEED_LINK.findAll(html).map { it.value }
            .firstNotNullOfOrNull { tag -> HREF.find(tag)?.groupValues?.get(1) }
            ?: throw IOException("no podcast feed at this link")
        val feedUrl = finalUrl.toHttpUrl().resolve(feedHref.replace("&amp;", "&"))?.toString()
            ?: throw IOException("bad feed address")
        val (feedFinal, feedBody) = fetch(feedUrl)
        return parseFeed(feedFinal, feedBody) ?: throw IOException("the feed couldn't be read")
    }

    private suspend fun fetch(url: String): Pair<String, ByteArray> = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.request.url.toString() to r.body!!.bytes()
        }
    }

    private fun parseFeed(url: String, body: ByteArray): PodcastSummary? {
        val head = String(body, 0, minOf(body.size, 2048), Charsets.UTF_8).trimStart('﻿', ' ', '\n', '\r', '\t')
        if (!(head.startsWith("<?xml") || head.contains("<rss") || head.contains("<feed"))) return null
        val feed = runCatching { FeedParser.parse(ByteArrayInputStream(body)) }.getOrNull() ?: return null
        if (feed.title.isBlank() && feed.episodes.isEmpty()) return null
        return PodcastSummary(
            feedUrl = url,
            title = feed.title.ifBlank { "Podcast" },
            author = feed.author,
            artworkUrl = feed.artworkUrl,
            genre = "From link",
        )
    }

    companion object {
        private val FEED_LINK = Regex("""<link[^>]+type=["']application/(rss|atom)\+xml["'][^>]*>""", RegexOption.IGNORE_CASE)
        private val HREF = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

        /** True for "https://…", "http://…" or "site.tld/path" typed without spaces. */
        fun looksLikeLink(text: String): Boolean {
            val t = text.trim()
            if (t.isEmpty() || t.contains(' ')) return false
            return t.startsWith("http://", true) || t.startsWith("https://", true) ||
                Regex("""^[\w-]+(\.[\w-]+)+/\S*$""").matches(t)
        }
    }
}
