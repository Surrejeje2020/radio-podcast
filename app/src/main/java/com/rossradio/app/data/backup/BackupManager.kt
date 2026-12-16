package com.rossradio.app.data.backup

import android.content.Context
import android.net.Uri
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.covers.StationCovers
import com.rossradio.app.data.db.EpisodeEntity
import com.rossradio.app.data.db.ListeningEntity
import com.rossradio.app.data.db.PodcastEntity
import com.rossradio.app.data.db.StationEntity
import com.rossradio.app.data.podcast.PodcastSummary
import com.rossradio.app.data.podcast.isCustomArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One saved preference: its type and value as text. */
@Serializable
data class SavedPref(val type: String, val value: String)

@Serializable
data class BackupFile(
    val format: Int = 1,
    val createdAt: Long = 0,
    val podcasts: List<PodcastEntity> = emptyList(),
    val episodes: List<EpisodeEntity> = emptyList(),
    val stations: List<StationEntity> = emptyList(),
    val listening: List<ListeningEntity> = emptyList(),
    val bookmarks: List<com.rossradio.app.data.db.BookmarkEntity> = emptyList(),
    val songs: List<com.rossradio.app.data.db.SongEntity> = emptyList(),
    /** Preference file name -> key -> value. */
    val prefs: Map<String, Map<String, SavedPref>> = emptyMap(),
)

/**
 * Backup and restore in a single .zip: followed podcasts, listening progress,
 * stations, settings and the user's own covers. Downloads are not included
 * (they can be downloaded again), nor the Podcast Index key.
 * Restoring merges with what is on the phone; nothing is deleted.
 */
class BackupManager(private val context: Context) {

    private val app = context.applicationContext as RossRadioApplication
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val coversDir = File(context.filesDir, "covers")

    /** Preferences that travel, by file; null means every key in the file. */
    private val savedPrefs: Map<String, Set<String>?> = mapOf(
        "rossradio" to setOf("auto_delete_days", "daily_check", "home_mode", "skip_silence", "even_volume", "system_colors", "news_feeds", "weekly_summary",
            "resume_on_headphones", "rewind_after_sleep", "auto_sleep", "auto_sleep_from", "auto_sleep_minutes"),
        "podcast_speed" to null,
        "podcast_settings" to null,
        "station_covers" to null,
        "alarm" to null,
    )

    suspend fun backup(target: Uri): String = withContext(Dispatchers.IO) {
        val podcastDao = app.database.podcastDao()
        val data = BackupFile(
            createdAt = System.currentTimeMillis(),
            podcasts = podcastDao.allPodcasts(),
            episodes = podcastDao.episodesWithProgress(),
            stations = app.database.stationDao().all(),
            listening = app.database.listeningDao().all(),
            bookmarks = app.database.bookmarkDao().allNow(),
            songs = app.database.songDao().allNow(),
            prefs = savedPrefs.mapValues { (file, keys) -> readPrefs(file, keys) },
        )
        val out = context.contentResolver.openOutputStream(target) ?: throw IOException("can't write the file")
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(JSON_NAME))
            zip.write(json.encodeToString(BackupFile.serializer(), data).toByteArray())
            zip.closeEntry()
            coversDir.listFiles()?.forEach { f ->
                zip.putNextEntry(ZipEntry("covers/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        val followed = data.podcasts.count { it.subscribedAt != null }
        val favourites = data.stations.count { it.favoriteSince != null }
        "Backup saved: $followed podcasts, $favourites favourite stations."
    }

    suspend fun restore(source: Uri): String = withContext(Dispatchers.IO) {
        var data: BackupFile? = null
        coversDir.mkdirs()
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("can't read the file")
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                when {
                    entry.name == JSON_NAME -> data = json.decodeFromString(BackupFile.serializer(), zip.readBytes().decodeToString())
                    entry.name.startsWith("covers/") && !entry.isDirectory -> {
                        val name = entry.name.substringAfterLast('/')
                        // Only plain file names, never paths that would leave the covers folder.
                        if (name.isNotBlank() && !name.startsWith(".")) File(coversDir, name).outputStream().use { zip.copyTo(it) }
                    }
                }
            }
        }
        val backup = data ?: throw IOException("this is not a RossRadio backup")

        val podcastDao = app.database.podcastDao()
        for (p in backup.podcasts) {
            val existing = podcastDao.podcastNow(p.feedUrl)
            val art = relocate(p.artworkUrl)
            if (existing == null) {
                // lastRefreshedAt 0: the first check doesn't announce the whole back catalogue.
                podcastDao.upsertPodcast(p.copy(artworkUrl = art, lastRefreshedAt = 0))
            } else {
                podcastDao.upsertPodcast(
                    existing.copy(
                        subscribedAt = existing.subscribedAt ?: p.subscribedAt,
                        artworkUrl = if (isCustomArtwork(art)) art else existing.artworkUrl,
                    ),
                )
            }
        }
        podcastDao.insertEpisodes(backup.episodes)
        backup.episodes.forEach { podcastDao.restoreProgress(it.id, it.positionMs, it.completed, it.lastPlayedAt) }

        val stationDao = app.database.stationDao()
        for (s in backup.stations) {
            val existing = stationDao.get(s.uuid)
            stationDao.upsert(
                (existing ?: s).copy(
                    favoriteSince = existing?.favoriteSince ?: s.favoriteSince,
                    lastPlayedAt = maxOf(existing?.lastPlayedAt ?: 0, s.lastPlayedAt ?: 0).takeIf { it > 0 },
                ),
            )
        }

        // Listening time: per day and item, the larger value wins, so restoring twice adds nothing.
        val listeningDao = app.database.listeningDao()
        for (row in backup.listening) {
            val existing = listeningDao.get(row.day, row.itemKey)
            if (existing == null || existing.seconds < row.seconds) listeningDao.put(row)
        }

        // Bookmarks: added unless the same moment is already saved.
        val bookmarkDao = app.database.bookmarkDao()
        for (b in backup.bookmarks) {
            if (bookmarkDao.count(b.episodeId, b.positionMs) == 0) bookmarkDao.insert(b.copy(id = 0))
        }

        val songDao = app.database.songDao()
        for (s in backup.songs) {
            if (songDao.count(s.stationKey, s.playedAt) == 0) songDao.insert(s.copy(id = 0))
        }

        backup.prefs.forEach { (file, values) -> writePrefs(file, values) }
        app.settings.reload()
        StationCovers.init(context)
        com.rossradio.app.alarm.Alarms.init(context)
        com.rossradio.app.alarm.Alarms.schedule(context)

        // Fetch the episodes of the restored podcasts in the background.
        app.appScope.launch { runCatching { app.podcasts.refreshSubscriptions(0) } }

        val followed = backup.podcasts.count { it.subscribedAt != null }
        val favourites = backup.stations.count { it.favoriteSince != null }
        "Restored $followed podcasts and $favourites favourite stations. Episodes are loading."
    }

    suspend fun exportOpml(target: Uri): String = withContext(Dispatchers.IO) {
        val subs = app.database.podcastDao().subscriptionsNow()
        val out = context.contentResolver.openOutputStream(target) ?: throw IOException("can't write the file")
        out.use { it.write(Opml.export(subs).toByteArray()) }
        "Exported ${subs.size} podcasts."
    }

    suspend fun importOpml(source: Uri): String = withContext(Dispatchers.IO) {
        val feeds = context.contentResolver.openInputStream(source)?.use { Opml.parse(it) }
            ?: throw IOException("can't read the file")
        if (feeds.isEmpty()) throw IOException("no podcasts in this file")
        val repo = app.podcasts
        var added = 0
        for ((title, url) in feeds) {
            val summary = PodcastSummary(feedUrl = url, title = title, author = "", artworkUrl = null, genre = "")
            repo.ensure(summary)
            if (repo.podcastNow(url)?.subscribedAt == null) {
                repo.setSubscribed(url, true)
                added++
            }
        }
        app.appScope.launch { runCatching { repo.refreshSubscriptions(0) } }
        "Added $added of ${feeds.size} podcasts. Episodes are loading."
    }

    /** A cover saved on another phone points to this phone's covers folder instead. */
    private fun relocate(url: String?): String? {
        if (!isCustomArtwork(url)) return url
        val name = Uri.parse(url).lastPathSegment ?: return null
        val file = File(coversDir, name)
        return if (file.exists()) Uri.fromFile(file).toString() else null
    }

    private fun readPrefs(file: String, keys: Set<String>?): Map<String, SavedPref> =
        context.getSharedPreferences(file, Context.MODE_PRIVATE).all
            .filterKeys { keys == null || it in keys }
            .mapNotNull { (k, v) ->
                when (v) {
                    is Boolean -> k to SavedPref("b", v.toString())
                    is Int -> k to SavedPref("i", v.toString())
                    is Long -> k to SavedPref("l", v.toString())
                    is Float -> k to SavedPref("f", v.toString())
                    is String -> k to SavedPref("s", v)
                    else -> null
                }
            }.toMap()

    private fun writePrefs(file: String, values: Map<String, SavedPref>) {
        if (file !in savedPrefs) return
        val allowed = savedPrefs[file]
        val editor = context.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
        values.filterKeys { allowed == null || it in allowed }.forEach { (k, p) ->
            when (p.type) {
                "b" -> editor.putBoolean(k, p.value.toBoolean())
                "i" -> p.value.toIntOrNull()?.let { editor.putInt(k, it) }
                "l" -> p.value.toLongOrNull()?.let { editor.putLong(k, it) }
                "f" -> p.value.toFloatOrNull()?.let { editor.putFloat(k, it) }
                "s" -> {
                    val v = if (file == "station_covers") relocate(p.value) else p.value
                    if (v != null) editor.putString(k, v)
                }
            }
        }
        editor.commit()
    }

    private companion object {
        const val JSON_NAME = "rossradio-backup.json"
    }
}
