package com.rossradio.app.data.radio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Station as returned by the radio-browser.info directory. */
@Serializable
data class StationDto(
    @SerialName("stationuuid") val uuid: String,
    val name: String,
    val url: String = "",
    @SerialName("url_resolved") val urlResolved: String = "",
    val favicon: String = "",
    val tags: String = "",
    val country: String = "",
    @SerialName("countrycode") val countryCode: String = "",
    val codec: String = "",
    val bitrate: Int = 0,
    val hls: Int = 0,
    @SerialName("lastcheckok") val lastCheckOk: Int = 1,
)

@Serializable
data class TagDto(val name: String, @SerialName("stationcount") val stationCount: Int = 0)

@Serializable
private data class ServerDto(val name: String)

/**
 * Client for the free, community-run radio-browser.info API.
 * It runs on several mirrors; we ask the directory for the current list and
 * fall back to the next mirror when one fails.
 */
class RadioBrowserApi(private val http: OkHttpClient) {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Volatile private var servers: List<String>? = null

    suspend fun search(
        name: String? = null,
        countryCode: String? = null,
        tag: String? = null,
        order: String = "clickcount",
        limit: Int = 60,
    ): List<StationDto> = get("json/stations/search") {
        if (!name.isNullOrBlank()) addQueryParameter("name", name.trim())
        if (!countryCode.isNullOrBlank()) addQueryParameter("countrycode", countryCode)
        if (!tag.isNullOrBlank()) {
            addQueryParameter("tag", tag)
            addQueryParameter("tagExact", "true")
        }
        addQueryParameter("order", order)
        addQueryParameter("reverse", "true")
        addQueryParameter("hidebroken", "true")
        addQueryParameter("limit", limit.toString())
    }.let { json.decodeFromString<List<StationDto>>(it) }

    suspend fun topTags(limit: Int = 40): List<TagDto> = get("json/tags") {
        addQueryParameter("order", "stationcount")
        addQueryParameter("reverse", "true")
        addQueryParameter("hidebroken", "true")
        addQueryParameter("limit", limit.toString())
    }.let { json.decodeFromString<List<TagDto>>(it) }

    /** Tells the directory a station was played (it ranks stations by clicks). */
    suspend fun registerClick(uuid: String) {
        runCatching { get("json/url/$uuid") {} }
    }

    private suspend fun get(path: String, query: HttpUrl.Builder.() -> Unit): String =
        withContext(Dispatchers.IO) {
            var lastError: IOException? = null
            for (host in mirrors()) {
                val url = "https://$host/$path".toHttpUrl().newBuilder().apply(query).build()
                try {
                    http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                        if (response.isSuccessful) return@withContext response.body!!.string()
                        lastError = IOException("HTTP ${response.code} from $host")
                    }
                } catch (e: IOException) {
                    lastError = e
                }
            }
            throw lastError ?: IOException("No radio directory server reachable")
        }

    private fun mirrors(): List<String> {
        servers?.let { return it }
        val discovered = runCatching {
            http.newCall(Request.Builder().url("https://all.api.radio-browser.info/json/servers").build())
                .execute().use { r ->
                    if (!r.isSuccessful) return@use emptyList()
                    json.decodeFromString<List<ServerDto>>(r.body!!.string()).map { it.name }.distinct().shuffled()
                }
        }.getOrDefault(emptyList())
        val list = (discovered + FALLBACK).distinct()
        if (discovered.isNotEmpty()) servers = list
        return list
    }

    private companion object {
        val FALLBACK = listOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info", "nl1.api.radio-browser.info")
    }
}
