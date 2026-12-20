package com.rossradio.app.data.podcast

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** A LibriVox book is a feed of chapters: it is followed and played like a podcast. */
fun isAudiobook(feedUrl: String?): Boolean = feedUrl != null && "librivox.org" in feedUrl

/**
 * LibriVox: free audiobooks of public-domain books, read by volunteers. Its books
 * show up among podcast search results, marked "Audiobook"; only Italian and English.
 */
class LibriVoxApi(http: OkHttpClient) : PodcastDirectory {
    private companion object {
        val ARTICLE = Regex("""^(?:(?:the|a|an|il|lo|la|i|gli|le|un|uno|una)\s+|(?:l|un|dell|nell)')""", RegexOption.IGNORE_CASE)
    }

    private val client = http.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    @Serializable
    private data class Response(val books: List<Book>? = null)

    @Serializable
    private data class Book(
        val id: String? = null,
        val title: String? = null,
        val language: String? = null,
        @SerialName("url_rss") val rss: String? = null,
        @SerialName("url_iarchive") val archive: String? = null,
        @SerialName("coverart_jpg") val cover: String? = null,
        @SerialName("coverart_thumbnail") val thumbnail: String? = null,
        val authors: List<Author>? = null,
    )

    @Serializable
    private data class Author(
        @SerialName("first_name") val first: String? = null,
        @SerialName("last_name") val last: String? = null,
    )

    override suspend fun search(term: String): List<PodcastSummary> = coroutineScope {
        val q = term.trim()
        if (q.length < 3) return@coroutineScope emptyList()
        // LibriVox matches titles from their start ("^"), and stores many without the
        // article ("Adventures of Pinocchio"): search as typed and without it, and by surname.
        val bare = q.replaceFirst(ARTICLE, "").trim()
        val byTitle = async { runCatching { query("title", "^$q") }.getOrDefault(emptyList()) }
        val byBare = async { if (bare != q && bare.length >= 3) runCatching { query("title", "^$bare") }.getOrDefault(emptyList()) else emptyList() }
        val byAuthor = async { runCatching { query("author", q.substringAfterLast(' ')) }.getOrDefault(emptyList()) }
        (byTitle.await() + byBare.await() + byAuthor.await())
            .filter { it.language.equals("Italian", true) || it.language.equals("English", true) }
            // Italian first: there are far fewer, they'd get lost among the English ones.
            .sortedBy { if (it.language.equals("Italian", true)) 0 else 1 }
            .mapNotNull { it.toSummary() }
            .distinctBy { it.feedUrl }
            .take(25)
    }

    private suspend fun query(field: String, value: String): List<Book> {
        val url = "https://librivox.org/api/feed/audiobooks/".toHttpUrl().newBuilder()
            .addQueryParameter(field, value)
            .addQueryParameter("format", "json")
            .addQueryParameter("coverart", "1")
            .addQueryParameter("limit", "30")
            .build()
        val text = runCatching { client.getText(url.toString()) }.getOrElse { return emptyList() }
        return lenientJson.decodeFromString<Response>(text).books.orEmpty()
    }

    private fun Book.toSummary(): PodcastSummary? {
        val feed = rss?.takeIf { it.startsWith("http") }?.replace("http://", "https://") ?: return null
        val name = title?.takeIf { it.isNotBlank() } ?: return null
        val author = authors.orEmpty().joinToString(", ") { listOfNotNull(it.first, it.last).joinToString(" ").trim() }
        // The cover from the API, else the one archive.org keeps for the book.
        val identifier = archive?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        val art = (cover ?: thumbnail)?.takeIf { it.startsWith("http") }?.replace("http://", "https://")
            ?: identifier?.let { "https://archive.org/services/img/$it" }
        val lang = if (language.equals("Italian", true)) "Italiano" else "English"
        return PodcastSummary(feedUrl = feed, title = name, author = author, artworkUrl = art, genre = "Audiobook · $lang")
    }
}
