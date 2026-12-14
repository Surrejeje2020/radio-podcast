package com.rossradio.app.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A radio station the user saved or listened to. */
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

    @Query("UPDATE stations SET lastPlayedAt = NULL WHERE lastPlayedAt IS NOT NULL")
    suspend fun clearHistory()

    @Query("DELETE FROM stations WHERE favoriteSince IS NULL AND lastPlayedAt IS NULL")
    suspend fun deleteUnused()
}

@Database(entities = [StationEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun stationDao(): StationDao
}
