package com.rossradio.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** A song (or programme) a station said was on air, and when. */
@Serializable
@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** "radio:<station id>". */
    val stationKey: String,
    val stationName: String,
    val text: String,
    val playedAt: Long,
)

@Dao
interface SongDao {
    @Insert
    suspend fun insert(song: SongEntity): Long

    @Query("SELECT * FROM songs WHERE stationKey = :stationKey ORDER BY playedAt DESC LIMIT 1")
    suspend fun last(stationKey: String): SongEntity?

    @Query("SELECT * FROM songs ORDER BY playedAt DESC LIMIT :limit")
    fun recent(limit: Int = 300): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE stationKey = :stationKey ORDER BY playedAt DESC LIMIT :limit")
    fun forStation(stationKey: String, limit: Int = 10): Flow<List<SongEntity>>

    /** Keeps the newest [keep] songs. */
    @Query("DELETE FROM songs WHERE id NOT IN (SELECT id FROM songs ORDER BY playedAt DESC LIMIT :keep)")
    suspend fun trim(keep: Int = 1000)

    @Query("DELETE FROM songs")
    suspend fun clear()

    @Query("SELECT * FROM songs")
    suspend fun allNow(): List<SongEntity>

    @Query("SELECT COUNT(*) FROM songs WHERE stationKey = :stationKey AND playedAt = :playedAt")
    suspend fun count(stationKey: String, playedAt: Long): Int
}
