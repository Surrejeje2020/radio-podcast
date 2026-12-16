package com.rossradio.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * Seconds of listening, one row per day and per station or podcast.
 * [itemKey] is "radio:<station id>" or "podcast:<feed url>".
 */
@Serializable
@Entity(tableName = "listening", primaryKeys = ["day", "itemKey"])
data class ListeningEntity(
    /** Local day, counted from 1 January 1970. */
    val day: Long,
    val kind: String,
    val itemKey: String,
    val title: String,
    val artworkUrl: String?,
    val seconds: Long,
    /** For an episode row: its podcast's [itemKey]. */
    val parentKey: String? = null,
) {
    companion object {
        const val RADIO = "radio"
        const val PODCAST = "podcast"
        /** One episode's share of its podcast's time; not counted in totals again. */
        const val EPISODE = "episode"
    }
}

/** Listening on one day, per kind. */
data class DayTotal(val day: Long, val kind: String, val seconds: Long)

/** A station or podcast with its listening time in a period. */
data class ListeningTotal(
    val kind: String,
    val itemKey: String,
    val title: String,
    val artworkUrl: String?,
    val seconds: Long,
)

@Dao
interface ListeningDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: ListeningEntity): Long

    @Query(
        "UPDATE listening SET seconds = seconds + :seconds, title = :title, " +
            "artworkUrl = COALESCE(:artworkUrl, artworkUrl) WHERE day = :day AND itemKey = :itemKey",
    )
    suspend fun addSeconds(day: Long, itemKey: String, title: String, artworkUrl: String?, seconds: Long)

    @Transaction
    suspend fun add(row: ListeningEntity) {
        if (insert(row) == -1L) addSeconds(row.day, row.itemKey, row.title, row.artworkUrl, row.seconds)
    }

    // The title and cover of the most recent day win.
    @Query(
        "SELECT l.kind, l.itemKey, " +
            "(SELECT title FROM listening WHERE itemKey = l.itemKey ORDER BY day DESC LIMIT 1) AS title, " +
            "(SELECT artworkUrl FROM listening WHERE itemKey = l.itemKey AND artworkUrl IS NOT NULL ORDER BY day DESC LIMIT 1) AS artworkUrl, " +
            "SUM(l.seconds) AS seconds FROM listening l WHERE l.day >= :fromDay AND l.kind != 'episode' " +
            "GROUP BY l.kind, l.itemKey ORDER BY seconds DESC",
    )
    fun totals(fromDay: Long): Flow<List<ListeningTotal>>

    @Query(
        "SELECT day, kind, SUM(seconds) AS seconds FROM listening " +
            "WHERE day >= :fromDay AND kind != 'episode' GROUP BY day, kind ORDER BY day",
    )
    fun perDay(fromDay: Long): Flow<List<DayTotal>>

    /** A podcast's most listened episodes in a period. */
    @Query(
        "SELECT l.kind, l.itemKey, " +
            "(SELECT title FROM listening WHERE itemKey = l.itemKey ORDER BY day DESC LIMIT 1) AS title, " +
            "NULL AS artworkUrl, SUM(l.seconds) AS seconds FROM listening l " +
            "WHERE l.parentKey = :podcastKey AND l.day >= :fromDay GROUP BY l.kind, l.itemKey ORDER BY seconds DESC LIMIT :limit",
    )
    fun topEpisodes(podcastKey: String, fromDay: Long, limit: Int = 5): Flow<List<ListeningTotal>>

    /** Totals for the days [fromDay, toDay), for the weekly summary. */
    @Query(
        "SELECT l.kind, l.itemKey, MAX(l.title) AS title, NULL AS artworkUrl, SUM(l.seconds) AS seconds " +
            "FROM listening l WHERE l.day >= :fromDay AND l.day < :toDay AND l.kind != 'episode' " +
            "GROUP BY l.kind, l.itemKey ORDER BY seconds DESC",
    )
    suspend fun totalsBetween(fromDay: Long, toDay: Long): List<ListeningTotal>

    @Query("SELECT * FROM listening")
    suspend fun all(): List<ListeningEntity>

    @Query("SELECT * FROM listening WHERE day = :day AND itemKey = :itemKey")
    suspend fun get(day: Long, itemKey: String): ListeningEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: ListeningEntity)

    @Query("DELETE FROM listening")
    suspend fun clear()
}
