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
    // "days" held days stored under the wrong date (the site answered with today's page).
    private const val KEY_DAYS = "days_v2"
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
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains("days")) prefs.edit().remove("days").apply()
        val raw = prefs.getString(KEY_DAYS, null) ?: return
        _days.value = runCatching { json.decodeFromString(daysSerializer, raw) }.getOrDefault(emptyMap())
    }

    fun cached(date: LocalDate): List<Program>? = days.value[date.toString()]

    private val readAt = mutableMapOf<String, Long>()

    /** Not read from the site in this run of the app for half an hour. */
    fun stale(date: LocalDate): Boolean = System.currentTimeMillis() - (readAt[date.toString()] ?: 0L) > 30 * 60_000L

    /** Keeps a day read from the site (or from the page opened in the app), drops old days. */
    fun store(context: Context, date: LocalDate, programs: List<Program>) {
        val today = LocalDate.now(ScheduleParser.ROME)
        val kept = days.value.filterKeys { runCatching { LocalDate.parse(it) }.getOrNull()?.let { d -> d >= today.minusDays(KEEP_DAYS) } == true }
        val next = kept + (date.toString() to programs)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_DAYS, json.encodeToString(daysSerializer, next)).apply()
        _days.value = next
        readAt[date.toString()] = System.currentTimeMillis()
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
        val (day, programs) = ScheduleParser.parseAny(html, date)
            ?: return@withContext Result.Failed("No programmes found for this day")
        // Kept under the day the page shows, never under the one asked for.
        store(app, day, programs)
        if (day != date) Result.Failed("The site didn't give this day") else Result.Ok(programs)
    }

    /**
     * All stored programmes on one line: each ends when the next one starts. Days read at
     * different times (or a day running past midnight into the next) can overlap; the
     * later programme wins, so only one is ever "on air".
     */
    fun timeline(days: Map<String, List<Program>> = this.days.value): List<Program> {
        val sorted = days.values.flatten().distinctBy { it.key }.sortedBy { it.start }
            // Two programmes at the same minute: keep the last one read.
            .let { list -> list.filterIndexed { i, p -> list.getOrNull(i + 1)?.start != p.start } }
        return sorted.mapIndexed { i, p ->
            val next = sorted.getOrNull(i + 1)?.start
            if (next != null && next < p.end) p.copy(end = next) else p
        }
    }

    /** [date]'s programmes, with the same corrected ends. */
    fun day(date: LocalDate, days: Map<String, List<Program>> = this.days.value): List<Program> {
        val keys = days[date.toString()].orEmpty().map { it.key }.toSet()
        return timeline(days).filter { it.key in keys }
    }

    /** What is on air at [at], from the stored days. */
    fun onAir(at: Long = System.currentTimeMillis()): Program? =
        timeline().lastOrNull { at >= it.start && at < it.end }

    /** The next programmes after now (the one on air first). */
    fun upcoming(count: Int, at: Long = System.currentTimeMillis()): List<Program> =
        timeline().filter { it.end > at }.take(count)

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
