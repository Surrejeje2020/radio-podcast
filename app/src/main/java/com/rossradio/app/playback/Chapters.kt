package com.rossradio.app.playback

import android.os.Bundle
import androidx.media3.common.Tracks
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** A chapter of an episode: where it starts and its title. */
data class Chapter(val startMs: Long, val title: String)

/**
 * Chapters come from two places: tags inside the MP3 file (ID3 "CHAP"), or a
 * JSON file the feed points to (Podcasting 2.0). Most podcasts have neither.
 */
object Chapters {

    @Serializable
    private data class File(val chapters: List<Item> = emptyList())

    @Serializable
    private data class Item(val startTime: Double = 0.0, val title: String? = null, val toc: Boolean? = null)

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }

    /** Chapters tagged inside the audio file, if any. */
    fun fromTracks(tracks: Tracks): List<Chapter> {
        val found = mutableListOf<Chapter>()
        for (group in tracks.groups) {
            for (i in 0 until group.length) {
                val metadata = group.getTrackFormat(i).metadata ?: continue
                for (j in 0 until metadata.length()) {
                    val frame = metadata[j] as? ChapterFrame ?: continue
                    val title = (0 until frame.subFrameCount)
                        .map { frame.getSubFrame(it) }
                        .filterIsInstance<TextInformationFrame>()
                        .firstOrNull { it.id == "TIT2" }
                        ?.values?.firstOrNull()
                    found += Chapter(frame.startTimeMs.toLong(), title?.takeIf { it.isNotBlank() } ?: "Chapter ${found.size + 1}")
                }
            }
        }
        return clean(found)
    }

    /** Chapters from the feed's JSON chapters file. */
    suspend fun fromUrl(http: OkHttpClient, url: String): List<Chapter> = withContext(Dispatchers.IO) {
        val body = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body!!.string()
        }
        clean(
            json.decodeFromString<File>(body).chapters
                .filter { it.toc != false }
                .mapIndexed { i, c -> Chapter((c.startTime * 1000).toLong(), c.title?.takeIf { it.isNotBlank() } ?: "Chapter ${i + 1}") },
        )
    }

    private fun clean(list: List<Chapter>) = list.distinctBy { it.startMs }.sortedBy { it.startMs }.takeIf { it.size >= 2 }.orEmpty()

    fun toBundle(list: List<Chapter>, into: Bundle) {
        into.putLongArray(EXTRA_STARTS, list.map { it.startMs }.toLongArray())
        into.putStringArrayList(EXTRA_TITLES, ArrayList(list.map { it.title }))
    }

    fun fromBundle(bundle: Bundle): List<Chapter> {
        val starts = bundle.getLongArray(EXTRA_STARTS) ?: return emptyList()
        val titles = bundle.getStringArrayList(EXTRA_TITLES) ?: return emptyList()
        return starts.indices.mapNotNull { i -> titles.getOrNull(i)?.let { Chapter(starts[i], it) } }
    }

    private const val EXTRA_STARTS = "chapterStarts"
    private const val EXTRA_TITLES = "chapterTitles"
}
