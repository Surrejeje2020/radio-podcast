package com.rossradio.app.data.podcast

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ParsedFeed(
    val title: String,
    val author: String,
    val artworkUrl: String?,
    val description: String,
    val episodes: List<ParsedEpisode>,
)

data class ParsedEpisode(
    val guid: String,
    val title: String,
    val audioUrl: String,
    val mimeType: String?,
    val publishedAt: Long,
    val durationMs: Long,
    val description: String,
    val artworkUrl: String?,
    val chaptersUrl: String? = null,
)

/** Reads a podcast RSS feed (RSS 2.0 with the usual iTunes tags). */
object FeedParser {

    private const val MAX_EPISODES = 300

    fun parse(input: InputStream): ParsedFeed {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)

        var title = ""
        var author = ""
        var artwork: String? = null
        var description = ""
        val episodes = mutableListOf<ParsedEpisode>()

        var item: ItemBuilder? = null
        var depthInImage = false

        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.END_TAG) {
                when (p.name) {
                    "item" -> {
                        item?.build()?.let { if (episodes.size < MAX_EPISODES) episodes += it }
                        item = null
                    }
                    "image" -> depthInImage = false
                }
                continue
            }
            if (p.eventType != XmlPullParser.START_TAG) continue
            val name = p.name
            val current = item
            if (current != null) {
                when (name) {
                    "title" -> current.title = p.text()
                    "guid" -> current.guid = p.text()
                    "enclosure" -> {
                        current.audioUrl = p.getAttributeValue(null, "url") ?: current.audioUrl
                        current.mimeType = p.getAttributeValue(null, "type")
                    }
                    "pubDate" -> current.published = parseDate(p.text())
                    "itunes:duration" -> current.durationMs = parseDuration(p.text())
                    "itunes:summary" -> if (current.description.isBlank()) current.description = p.text()
                    "description", "content:encoded" -> {
                        val text = p.text()
                        if (current.description.isBlank() || name == "description") current.description = text
                    }
                    "itunes:image" -> current.artwork = p.getAttributeValue(null, "href")
                    "podcast:chapters" -> current.chapters = p.getAttributeValue(null, "url")
                }
            } else {
                when (name) {
                    "item" -> item = ItemBuilder()
                    "title" -> if (title.isEmpty() && !depthInImage) title = p.text()
                    "itunes:author" -> if (author.isEmpty()) author = p.text()
                    "managingEditor" -> if (author.isEmpty()) author = p.text()
                    "description", "itunes:summary" -> if (description.isEmpty()) description = p.text()
                    "itunes:image" -> artwork = p.getAttributeValue(null, "href") ?: artwork
                    "image" -> depthInImage = true
                    "url" -> if (depthInImage && artwork == null) artwork = p.text()
                }
            }
        }
        return ParsedFeed(title.trim(), author.trim(), artwork?.trim(), stripHtml(description), episodes)
    }

    private class ItemBuilder {
        var guid = ""
        var title = ""
        var audioUrl = ""
        var mimeType: String? = null
        var published = 0L
        var durationMs = 0L
        var description = ""
        var artwork: String? = null
        var chapters: String? = null

        fun build(): ParsedEpisode? {
            if (audioUrl.isBlank()) return null
            return ParsedEpisode(
                guid = guid.ifBlank { audioUrl },
                title = title.trim().ifBlank { "Untitled episode" },
                audioUrl = audioUrl.trim(),
                mimeType = mimeType,
                publishedAt = published,
                durationMs = durationMs,
                description = stripHtml(description),
                artworkUrl = artwork?.trim(),
                chaptersUrl = chapters?.trim()?.takeIf { it.startsWith("http") },
            )
        }
    }

    /** Text of the current element; skips any nested tags. */
    private fun XmlPullParser.text(): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (next()) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(text)
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return sb.toString().trim()
    }

    fun parseDuration(raw: String): Long {
        val parts = raw.trim().split(':').map { it.trim().toDoubleOrNull() ?: return 0 }
        val seconds = parts.fold(0.0) { acc, v -> acc * 60 + v }
        return (seconds * 1000).toLong()
    }

    private val legacyFormats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd MMM yyyy HH:mm zzz",
        "dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd MMM yyyy HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
    )

    fun parseDate(raw: String): Long {
        val s = raw.trim().replace(Regex("\\s+"), " ")
        runCatching { return ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        for (pattern in legacyFormats) {
            runCatching {
                return SimpleDateFormat(pattern, Locale.US).apply { isLenient = true }.parse(s)!!.time
            }
        }
        return 0
    }

    fun stripHtml(html: String): String =
        html.replace(Regex("<br\\s*/?>|</p>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n\\s*\\n+"), "\n\n")
            .trim()
}
