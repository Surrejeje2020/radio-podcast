package com.rossradio.app.schedule

import android.content.Context
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.radio.Station
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.time.LocalDate

/** Radio Radicale's daily schedule: downloaded from its site, kept on the phone for a few days. */
object RadioRadicale {
    private const val PREFS = "rr_schedule"
    private const val KEY_DAYS = "days"
    private const val KEY_STATION = "station_uuid"
    private const val KEEP_DAYS = 3L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val daysSerializer = MapSerializer(String.serializer(), ListSerializer(Program.serializer()))

    sealed interface Result {
        data class Ok(val programs: List<Program>) : Result
        /** The site asked for its "I'm not a robot" check: open the page in the app to pass it. */
        data object Check : Result
        data class Failed(val reason: String) : Result
    }

    private val _days = MutableStateFlow<Map<String, List<Program>>>(emptyMap())
    /** Days already read, by date ("2026-12-16"). */
    val days: StateFlow<Map<String, List<Program>>> = _days.asStateFlow()

    fun init(context: Context) {
        if (_days.value.isNotEmpty()) return
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_DAYS, null) ?: return
        _days.value = runCatching { json.decodeFromString(daysSerializer, raw) }.getOrDefault(emptyMap())
    }

    fun cached(date: LocalDate): List<Program>? = days.value[date.toString()]

    /** Keeps a day read from the site (or from the page opened in the app), drops old days. */
    fun store(context: Context, date: LocalDate, programs: List<Program>) {
        val today = LocalDate.now(ScheduleParser.ROME)
        val kept = days.value.filterKeys { runCatching { LocalDate.parse(it) }.getOrNull()?.let { d -> d >= today.minusDays(KEEP_DAYS) } == true }
        val next = kept + (date.toString() to programs)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_DAYS, json.encodeToString(daysSerializer, next)).apply()
        _days.value = next
        ScheduleMarks.applyRules(context, programs)
        com.rossradio.app.widget.SmartWidget.refresh(context)
    }

    /** Reads [date]'s schedule from radioradicale.it. */
    suspend fun fetch(context: Context, date: LocalDate): Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext as RossRadioApplication
        // The site is for people: ask like a phone's browser does.
        val client = app.http.newBuilder().apply { interceptors().clear() }.build()
        val request = Request.Builder()
            .url(ScheduleParser.url(date))
            .header("User-Agent", BROWSER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Accept-Language", "it-IT,it;q=0.9")
            // After you passed the site's check in the app, its cookie lets us in.
            .apply {
                runCatching { android.webkit.CookieManager.getInstance().getCookie(ScheduleParser.url(date)) }
                    .getOrNull()?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
            }
            .build()
        val html = runCatching { client.newCall(request).execute().use { if (it.isSuccessful) it.body?.string() else null } }
            .getOrElse { return@withContext Result.Failed("No connection") }
            ?: return@withContext Result.Failed("The site didn't answer")
        if (ScheduleParser.isChallenge(html)) return@withContext Result.Check
        val programs = ScheduleParser.parse(html, date)
        if (programs.isEmpty()) return@withContext Result.Failed("No programmes found for this day")
        store(app, date, programs)
        Result.Ok(programs)
    }

    /** What is on air at [at], from the stored days. */
    fun onAir(at: Long = System.currentTimeMillis()): Program? =
        days.value.values.flatten().firstOrNull { at >= it.start && at < it.end }

    /** The next programmes after now (the one on air first). */
    fun upcoming(count: Int, at: Long = System.currentTimeMillis()): List<Program> =
        days.value.values.flatten().distinctBy { it.key }.filter { it.end > at }.sortedBy { it.start }.take(count)

    fun isRadioRadicale(name: String?): Boolean = name?.contains("radio radicale", ignoreCase = true) == true

    /**
     * Radio Radicale's station: from your favourites or recent ones, else from the radio
     * directory. Saved among the stations so an alarm can play it.
     */
    suspend fun station(context: Context): Station? {
        val app = context.applicationContext as RossRadioApplication
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_STATION, null)?.let { uuid -> runCatching { app.radio.get(uuid) }.getOrNull()?.let { return it } }
        val mine = runCatching { app.radio.favoritesNow() + app.radio.recentNow() }.getOrDefault(emptyList())
        val found = mine.firstOrNull { isRadioRadicale(it.name) && !it.isHls }
            ?: runCatching { app.radio.search("Radio Radicale", null, null) }.getOrDefault(emptyList())
                .filter { isRadioRadicale(it.name) && !it.isHls }
                .maxByOrNull { it.bitrate }
            ?: return null
        if (mine.none { it.uuid == found.uuid }) runCatching { app.radio.onPlayed(found) }
        prefs.edit().putString(KEY_STATION, found.uuid).apply()
        return found
    }

    private const val BROWSER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
}
