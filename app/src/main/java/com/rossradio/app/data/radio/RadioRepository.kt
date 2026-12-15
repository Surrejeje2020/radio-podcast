package com.rossradio.app.data.radio

import androidx.media3.common.MediaItem
import com.rossradio.app.data.db.StationDao
import com.rossradio.app.data.db.StationEntity
import com.rossradio.app.playback.Media
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Station shown in the app: from the directory, or saved locally. */
data class Station(
    val uuid: String,
    val name: String,
    val streamUrl: String,
    val faviconUrl: String?,
    val tags: List<String>,
    val country: String,
    val countryCode: String,
    val codec: String,
    val bitrate: Int,
    val isHls: Boolean,
) {
    /** e.g. "Italy · MP3 128 kbps" */
    val details: String
        get() = listOfNotNull(
            country.takeIf { it.isNotBlank() },
            listOfNotNull(
                codec.takeIf { it.isNotBlank() && it != "UNKNOWN" },
                bitrate.takeIf { it > 0 }?.let { "$it kbps" },
            ).joinToString(" ").takeIf { it.isNotBlank() },
        ).joinToString(" · ")

    fun toMediaItem(): MediaItem = Media.radioStation(
        id = uuid,
        name = name,
        streamUrl = streamUrl,
        description = tags.take(3).joinToString(", ").ifBlank { details },
        artworkUrl = com.rossradio.app.data.covers.StationCovers.get(uuid) ?: faviconUrl,
        isHls = isHls,
    )
}

class RadioRepository(private val api: RadioBrowserApi, private val dao: StationDao) {

    val favorites: Flow<List<Station>> = dao.favorites().map { list -> list.map { it.toStation() } }
    val recent: Flow<List<Station>> = dao.recent().map { list -> list.map { it.toStation() } }
    val favoriteIds: Flow<Set<String>> = dao.favoriteIds().map { it.toSet() }

    suspend fun favoritesNow(): List<Station> = dao.favoritesNow().map { it.toStation() }
    suspend fun recentNow(): List<Station> = dao.recentNow().map { it.toStation() }
    suspend fun get(uuid: String): Station? = dao.get(uuid)?.toStation()

    suspend fun search(name: String?, countryCode: String?, tag: String?): List<Station> =
        api.search(name = name, countryCode = countryCode, tag = tag)
            .filter { it.lastCheckOk == 1 }
            .mapNotNull { it.toStation() }
            .distinctBy { it.streamUrl }

    suspend fun topTags(): List<String> = api.topTags().map { it.name }.filter { it.length in 2..20 }

    suspend fun toggleFavorite(station: Station) {
        val existing = dao.get(station.uuid)
        val now = System.currentTimeMillis()
        val updated = (existing ?: station.toEntity()).let {
            it.copy(favoriteSince = if (it.favoriteSince == null) now else null)
        }
        dao.upsert(updated)
        dao.deleteUnused()
    }

    /** Remembers the station in "Recently played" and counts the play in the directory. */
    suspend fun onPlayed(station: Station) {
        val existing = dao.get(station.uuid)
        val base = station.toEntity().copy(favoriteSince = existing?.favoriteSince)
        dao.upsert(base.copy(lastPlayedAt = System.currentTimeMillis()))
        api.registerClick(station.uuid)
    }

    suspend fun clearHistory() {
        dao.clearHistory()
        dao.deleteUnused()
    }
}

private fun StationDto.toStation(): Station? {
    val stream = urlResolved.ifBlank { url }
    if (stream.isBlank()) return null
    return Station(
        uuid = uuid,
        name = name.trim(),
        streamUrl = stream,
        faviconUrl = favicon.takeIf { it.startsWith("http") },
        tags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() },
        country = country,
        countryCode = countryCode,
        codec = codec,
        bitrate = bitrate,
        isHls = hls == 1,
    )
}

private fun StationEntity.toStation() = Station(
    uuid = uuid,
    name = name,
    streamUrl = streamUrl,
    faviconUrl = faviconUrl,
    tags = tags.split(',').filter { it.isNotEmpty() },
    country = country,
    countryCode = countryCode,
    codec = codec,
    bitrate = bitrate,
    isHls = isHls,
)

private fun Station.toEntity() = StationEntity(
    uuid = uuid,
    name = name,
    streamUrl = streamUrl,
    faviconUrl = faviconUrl,
    tags = tags.joinToString(","),
    country = country,
    countryCode = countryCode,
    codec = codec,
    bitrate = bitrate,
    isHls = isHls,
)
