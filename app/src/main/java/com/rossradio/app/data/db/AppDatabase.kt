package com.rossradio.app.data.db

import kotlinx.serialization.Serializable
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** A radio station the user saved or listened to. */
@Serializable
@Entity(tableName = "stations")
data class StationEntity(
    @PrimaryKey val uuid: String,
    val name: String,
    val streamUrl: String,
    val faviconUrl: String?,
    val tags: String,
    val country: String,
    val countryCode: String,
    val codec: String,
    val bitrate: Int,
    val isHls: Boolean,
    val favoriteSince: Long? = null,
    val lastPlayedAt: Long? = null,
)

@Dao
interface StationDao {
    @Query("SELECT * FROM stations WHERE favoriteSince IS NOT NULL ORDER BY favoriteSince DESC")
    fun favorites(): Flow<List<StationEntity>>

    @Query("SELECT * FROM stations WHERE favoriteSince IS NOT NULL ORDER BY favoriteSince DESC")
    suspend fun favoritesNow(): List<StationEntity>

    @Query("SELECT * FROM stations WHERE lastPlayedAt IS NOT NULL ORDER BY lastPlayedAt DESC LIMIT :limit")
    fun recent(limit: Int = 30): Flow<List<StationEntity>>

    @Query("SELECT * FROM stations WHERE lastPlayedAt IS NOT NULL ORDER BY lastPlayedAt DESC LIMIT :limit")
    suspend fun recentNow(limit: Int = 30): List<StationEntity>

    @Query("SELECT uuid FROM stations WHERE favoriteSince IS NOT NULL")
    fun favoriteIds(): Flow<List<String>>

    @Query("SELECT * FROM stations WHERE uuid = :uuid")
    suspend fun get(uuid: String): StationEntity?

    @Upsert
    suspend fun upsert(station: StationEntity)

    @Query("SELECT * FROM stations")
    suspend fun all(): List<StationEntity>

    @Query("UPDATE stations SET lastPlayedAt = NULL WHERE lastPlayedAt IS NOT NULL")
    suspend fun clearHistory()

    @Query("DELETE FROM stations WHERE favoriteSince IS NULL AND lastPlayedAt IS NULL")
    suspend fun deleteUnused()
}

/** A podcast feed: subscribed when [subscribedAt] is set, otherwise just opened once. */
@Serializable
@Entity(tableName = "podcasts")
data class PodcastEntity(
    @PrimaryKey val feedUrl: String,
    val title: String,
    val author: String,
    val artworkUrl: String?,
    val description: String,
    val subscribedAt: Long? = null,
    val lastRefreshedAt: Long = 0,
)

@Serializable
@Entity(tableName = "episodes")
data class EpisodeEntity(
    @PrimaryKey val id: String,
    val feedUrl: String,
    val guid: String,
    val title: String,
    val audioUrl: String,
    val mimeType: String?,
    val publishedAt: Long,
    val durationMs: Long,
    val description: String,
    val artworkUrl: String?,
    val positionMs: Long = 0,
    val completed: Boolean = false,
    val lastPlayedAt: Long? = null,
    /** Podcasting 2.0 chapters file (JSON), when the feed has one. */
    val chaptersUrl: String? = null,
)

/** A finished download and its podcast, for auto-delete. */
data class SavedDownload(val episodeId: String, val feedUrl: String, val downloadedAt: Long?)

/** Episode joined with its podcast's title and artwork, for lists across podcasts. */
data class EpisodeWithPodcast(
    val id: String,
    val feedUrl: String,
    val title: String,
    val audioUrl: String,
    val mimeType: String?,
    val publishedAt: Long,
    val durationMs: Long,
    val description: String,
    val artworkUrl: String?,
    val positionMs: Long,
    val completed: Boolean,
    val lastPlayedAt: Long?,
    val podcastTitle: String,
    val podcastArtworkUrl: String?,
    /** [DownloadEntity.state], or null when the episode was never downloaded. */
    val downloadState: Int?,
    val downloadBytes: Long?,
    val downloadTotal: Long?,
) {
    val isDownloaded: Boolean get() = downloadState == DownloadEntity.DONE
    val isDownloading: Boolean get() = downloadState == DownloadEntity.QUEUED || downloadState == DownloadEntity.RUNNING
}

/** An episode saved on the phone, or on its way there. */
@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val episodeId: String,
    val state: Int,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val filePath: String? = null,
    val downloadedAt: Long? = null,
) {
    companion object {
        const val QUEUED = 0
        const val RUNNING = 1
        const val DONE = 2
        const val FAILED = 3
    }
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads WHERE episodeId = :episodeId")
    suspend fun get(episodeId: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE state = 2")
    suspend fun done(): List<DownloadEntity>

    @Upsert
    suspend fun upsert(download: DownloadEntity)

    @Query("UPDATE downloads SET state = 1, bytesDone = :done, bytesTotal = :total WHERE episodeId = :episodeId")
    suspend fun progress(episodeId: String, done: Long, total: Long)

    @Query("DELETE FROM downloads WHERE episodeId = :episodeId")
    suspend fun delete(episodeId: String)

    @Query("SELECT COALESCE(SUM(bytesDone), 0) FROM downloads WHERE state = 2")
    fun totalBytes(): Flow<Long>
}

private const val EPISODE_COLUMNS = """
    e.id, e.feedUrl, e.title, e.audioUrl, e.mimeType, e.publishedAt, e.durationMs, e.description,
    e.artworkUrl, e.positionMs, e.completed, e.lastPlayedAt,
    p.title AS podcastTitle, p.artworkUrl AS podcastArtworkUrl,
    d.state AS downloadState, d.bytesDone AS downloadBytes, d.bytesTotal AS downloadTotal
"""

@Dao
interface PodcastDao {
    @Query("SELECT * FROM podcasts WHERE subscribedAt IS NOT NULL ORDER BY title COLLATE NOCASE")
    fun subscriptions(): Flow<List<PodcastEntity>>

    @Query("SELECT * FROM podcasts WHERE subscribedAt IS NOT NULL ORDER BY title COLLATE NOCASE")
    suspend fun subscriptionsNow(): List<PodcastEntity>

    @Query("SELECT * FROM podcasts WHERE feedUrl = :feedUrl")
    fun podcast(feedUrl: String): Flow<PodcastEntity?>

    @Query("SELECT * FROM podcasts WHERE feedUrl = :feedUrl")
    suspend fun podcastNow(feedUrl: String): PodcastEntity?

    @Upsert
    suspend fun upsertPodcast(podcast: PodcastEntity)

    @Query("SELECT * FROM podcasts")
    suspend fun allPodcasts(): List<PodcastEntity>

    /** Episodes with something worth keeping in a backup: progress, played, or listened to. */
    @Query("SELECT * FROM episodes WHERE positionMs > 0 OR completed = 1 OR lastPlayedAt IS NOT NULL")
    suspend fun episodesWithProgress(): List<EpisodeEntity>

    /** Puts back progress from a backup unless the phone has newer progress. */
    @Query(
        "UPDATE episodes SET positionMs = :positionMs, completed = :completed, lastPlayedAt = :lastPlayedAt " +
            "WHERE id = :id AND COALESCE(lastPlayedAt, 0) <= COALESCE(:lastPlayedAt, 0)",
    )
    suspend fun restoreProgress(id: String, positionMs: Long, completed: Boolean, lastPlayedAt: Long?)

    @Query("SELECT d.episodeId AS episodeId, e.feedUrl AS feedUrl, d.downloadedAt AS downloadedAt FROM downloads d JOIN episodes e ON e.id = d.episodeId WHERE d.state = 2")
    suspend fun finishedDownloads(): List<SavedDownload>

    @Query("UPDATE podcasts SET subscribedAt = :subscribedAt WHERE feedUrl = :feedUrl")
    suspend fun setSubscribed(feedUrl: String, subscribedAt: Long?)

    /** New episodes only: keeps the listening progress of the ones we already have. */
    /** Row ids of the inserted episodes; -1 for those already stored. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEpisodes(episodes: List<EpisodeEntity>): List<Long>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE e.feedUrl = :feedUrl ORDER BY e.publishedAt DESC")
    fun episodes(feedUrl: String): Flow<List<EpisodeWithPodcast>>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE e.feedUrl = :feedUrl ORDER BY e.publishedAt DESC LIMIT :limit")
    suspend fun episodesNow(feedUrl: String, limit: Int = 100): List<EpisodeWithPodcast>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE e.id = :id")
    suspend fun episode(id: String): EpisodeWithPodcast?

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE e.positionMs > 0 AND e.completed = 0 ORDER BY e.lastPlayedAt DESC LIMIT :limit")
    fun inProgress(limit: Int = 20): Flow<List<EpisodeWithPodcast>>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE e.positionMs > 0 AND e.completed = 0 ORDER BY e.lastPlayedAt DESC LIMIT :limit")
    suspend fun inProgressNow(limit: Int = 20): List<EpisodeWithPodcast>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE p.subscribedAt IS NOT NULL AND e.feedUrl NOT LIKE '%librivox.org%' ORDER BY e.publishedAt DESC LIMIT :limit")
    fun latest(limit: Int = 30): Flow<List<EpisodeWithPodcast>>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE p.subscribedAt IS NOT NULL AND e.feedUrl NOT LIKE '%librivox.org%' ORDER BY e.publishedAt DESC LIMIT :limit")
    suspend fun latestNow(limit: Int = 30): List<EpisodeWithPodcast>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE e.completed = 1 AND e.lastPlayedAt IS NOT NULL ORDER BY e.lastPlayedAt DESC LIMIT :limit")
    fun played(limit: Int = 30): Flow<List<EpisodeWithPodcast>>

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE d.state IS NOT NULL AND e.feedUrl NOT LIKE 'rossradio:%' ORDER BY d.downloadedAt IS NULL DESC, d.downloadedAt DESC")
    fun downloads(): Flow<List<EpisodeWithPodcast>>

    /** Programmes recorded from the radio, newest first. */
    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl JOIN downloads d ON d.episodeId = e.id WHERE e.feedUrl = :feedUrl AND d.state = 2 ORDER BY e.publishedAt DESC")
    fun recordings(feedUrl: String = "rossradio:recordings"): Flow<List<EpisodeWithPodcast>>

    @Query("DELETE FROM episodes WHERE id = :id")
    suspend fun deleteEpisode(id: String)

    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE d.state = 2 ORDER BY d.downloadedAt DESC")
    suspend fun downloadedNow(): List<EpisodeWithPodcast>

    @Query("SELECT e.id FROM episodes e JOIN downloads d ON d.episodeId = e.id WHERE e.completed = 1 AND e.id NOT LIKE 'rec-%'")
    suspend fun finishedDownloadIds(): List<String>

    @Query("UPDATE episodes SET positionMs = :positionMs, completed = :completed, lastPlayedAt = :now, durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END WHERE id = :id")
    suspend fun saveProgress(id: String, positionMs: Long, durationMs: Long, completed: Boolean, now: Long)

    @Query("UPDATE episodes SET completed = :completed, positionMs = 0 WHERE id = :id")
    suspend fun setCompleted(id: String, completed: Boolean)

    /** Episodes of followed podcasts whose title or description contains [pattern] (a LIKE pattern). */
    @Query("SELECT $EPISODE_COLUMNS FROM episodes e JOIN podcasts p ON p.feedUrl = e.feedUrl LEFT JOIN downloads d ON d.episodeId = e.id WHERE p.subscribedAt IS NOT NULL AND (e.title LIKE :pattern OR e.description LIKE :pattern) ORDER BY e.publishedAt DESC LIMIT 100")
    fun searchEpisodes(pattern: String): Flow<List<EpisodeWithPodcast>>

    @Query("SELECT chaptersUrl FROM episodes WHERE id = :id")
    suspend fun chaptersUrl(id: String): String?

    @Query("UPDATE episodes SET chaptersUrl = :url WHERE id = :id")
    suspend fun setChaptersUrl(id: String, url: String)

    @Query("UPDATE episodes SET completed = 1, positionMs = 0 WHERE feedUrl = :feedUrl")
    suspend fun setAllCompleted(feedUrl: String)

    @Query("SELECT e.id FROM episodes e JOIN downloads d ON d.episodeId = e.id WHERE e.feedUrl = :feedUrl")
    suspend fun downloadedIds(feedUrl: String): List<String>
}

@Database(
    entities = [StationEntity::class, PodcastEntity::class, EpisodeEntity::class, DownloadEntity::class, ListeningEntity::class, BookmarkEntity::class, SongEntity::class],
    version = 8,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun stationDao(): StationDao
    abstract fun podcastDao(): PodcastDao
    abstract fun downloadDao(): DownloadDao
    abstract fun listeningDao(): ListeningDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun songDao(): SongDao

    companion object {
        /** Adds the podcast tables and keeps the radio favourites from version 1. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `podcasts` (`feedUrl` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`author` TEXT NOT NULL, `artworkUrl` TEXT, `description` TEXT NOT NULL, `subscribedAt` INTEGER, " +
                        "`lastRefreshedAt` INTEGER NOT NULL, PRIMARY KEY(`feedUrl`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `episodes` (`id` TEXT NOT NULL, `feedUrl` TEXT NOT NULL, `guid` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `audioUrl` TEXT NOT NULL, `mimeType` TEXT, `publishedAt` INTEGER NOT NULL, " +
                        "`durationMs` INTEGER NOT NULL, `description` TEXT NOT NULL, `artworkUrl` TEXT, " +
                        "`positionMs` INTEGER NOT NULL, `completed` INTEGER NOT NULL, `lastPlayedAt` INTEGER, PRIMARY KEY(`id`))",
                )
            }
        }

        /** Adds the downloads table. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `downloads` (`episodeId` TEXT NOT NULL, `state` INTEGER NOT NULL, " +
                        "`bytesDone` INTEGER NOT NULL, `bytesTotal` INTEGER NOT NULL, `filePath` TEXT, " +
                        "`downloadedAt` INTEGER, PRIMARY KEY(`episodeId`))",
                )
            }
        }

        /** Adds the chapters file address to episodes. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `chaptersUrl` TEXT")
            }
        }

        /** Adds the history of songs heard on the radio. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `songs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`stationKey` TEXT NOT NULL, `stationName` TEXT NOT NULL, `text` TEXT NOT NULL, `playedAt` INTEGER NOT NULL)",
                )
            }
        }

        /** Adds bookmarks in episodes. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`episodeId` TEXT NOT NULL, `feedUrl` TEXT NOT NULL, `positionMs` INTEGER NOT NULL, " +
                        "`note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
                )
            }
        }

        /** Listening per episode: the podcast an episode row belongs to. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `listening` ADD COLUMN `parentKey` TEXT")
            }
        }

        /** Adds the listening statistics. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `listening` (`day` INTEGER NOT NULL, `kind` TEXT NOT NULL, " +
                        "`itemKey` TEXT NOT NULL, `title` TEXT NOT NULL, `artworkUrl` TEXT, `seconds` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`day`, `itemKey`))",
                )
            }
        }
    }
}
