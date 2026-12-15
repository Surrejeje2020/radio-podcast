package com.rossradio.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** A moment saved in an episode, with an optional note. */
@Serializable
@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val episodeId: String,
    val feedUrl: String,
    val positionMs: Long,
    val note: String,
    val createdAt: Long,
)

/** A bookmark with its episode's and podcast's names, for lists. */
data class BookmarkWithEpisode(
    val id: Long,
    val episodeId: String,
    val feedUrl: String,
    val positionMs: Long,
    val note: String,
    val createdAt: Long,
    val episodeTitle: String,
    val podcastTitle: String,
    val artworkUrl: String?,
)

@Dao
interface BookmarkDao {
    @Insert
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        "SELECT b.id, b.episodeId, b.feedUrl, b.positionMs, b.note, b.createdAt, e.title AS episodeTitle, " +
            "p.title AS podcastTitle, COALESCE(e.artworkUrl, p.artworkUrl) AS artworkUrl " +
            "FROM bookmarks b JOIN episodes e ON e.id = b.episodeId JOIN podcasts p ON p.feedUrl = e.feedUrl " +
            "ORDER BY b.createdAt DESC",
    )
    fun all(): Flow<List<BookmarkWithEpisode>>

    @Query("SELECT * FROM bookmarks")
    suspend fun allNow(): List<BookmarkEntity>

    @Query("SELECT COUNT(*) FROM bookmarks WHERE episodeId = :episodeId AND positionMs = :positionMs")
    suspend fun count(episodeId: String, positionMs: Long): Int
}
