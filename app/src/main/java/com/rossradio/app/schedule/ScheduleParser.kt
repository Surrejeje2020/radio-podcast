package com.rossradio.app.schedule

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** One programme of Radio Radicale's schedule. Times are epoch milliseconds. */
@Serializable
data class Program(val start: Long, val end: Long, val title: String) {
    /** Stable name of this programme on this day, used for marks. */
    val key: String get() = "$start|$title"
}

/**
 * Reads the day's schedule from radioradicale.it/palinsesto?data=YYYY-MM-DD: a table of
 * times ("06:15") and titles. Pure Kotlin so it can be tested without a phone.
 */
object ScheduleParser {
    val ROME: ZoneId = ZoneId.of("Europe/Rome")

    private val time = Regex("""^(\d{1,2})[:.](\d{2})$""")
    private val timeAndTitle = Regex("""^(\d{1,2})[:.](\d{2})\s+(.+)$""")
    private val blockTag = Regex("""<\s*/?\s*(br|tr|td|th|div|p|li|ul|ol|h[1-6]|table|tbody|thead|section|article|header|footer|dt|dd)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val anyTag = Regex("""<[^>]+>""")
    private val dropped = Regex("""<(script|style|noscript)\b[^>]*>.*?</\1\s*>|<!--.*?-->""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val spaces = Regex("""[ \t ]+""")

    private val header = Regex("""Palinsesto di\s+\S+\s+(\d{1,2})\s+(\p{L}+)\s+(\d{4})""", RegexOption.IGNORE_CASE)
    private val months = listOf("gennaio", "febbraio", "marzo", "aprile", "maggio", "giugno", "luglio", "agosto", "settembre", "ottobre", "novembre", "dicembre")

    /** The day the page is really about, from its heading "Palinsesto di Mercoledì 16 Dicembre 2026". */
    fun headerDate(html: String): LocalDate? {
        val text = lines(html).firstOrNull { it.startsWith("Palinsesto di", ignoreCase = true) } ?: return null
        val m = header.find(text) ?: return null
        val month = months.indexOf(m.groupValues[2].lowercase()).takeIf { it >= 0 } ?: return null
        return runCatching { LocalDate.of(m.groupValues[3].toInt(), month + 1, m.groupValues[1].toInt()) }.getOrNull()
    }

    /**
     * The programmes of the day the page is really about, with that day; null when the page
     * has none. The site may answer with today's page whatever day was asked for.
     */
    fun parseAny(html: String, asked: LocalDate): Pair<LocalDate, List<Program>>? {
        val day = headerDate(html) ?: asked
        return parse(html, day).takeIf { it.isNotEmpty() }?.let { day to it }
    }

    /** The page is Google's "I'm not a robot" check instead of the schedule. */
    fun isChallenge(html: String): Boolean =
        html.contains("recaptcha", ignoreCase = true) && !html.contains("Palinsesto di", ignoreCase = true)

    /** The page's text, one line per table cell or paragraph. */
    fun lines(html: String): List<String> =
        decode(html.replace(dropped, " ").replace(blockTag, "\n").replace(anyTag, ""))
            .lines()
            .map { it.replace(spaces, " ").trim() }
            .filter { it.isNotEmpty() }

    /** The programmes of [date], in order; empty when the page has none. After midnight counts as the next day. */
    fun parse(html: String, date: LocalDate): List<Program> {
        val all = lines(html)
        val from = all.indexOfFirst { it.startsWith("Palinsesto di", ignoreCase = true) }.let { if (it < 0) 0 else it + 1 }
        val text = all.drop(from)
        val found = mutableListOf<Pair<LocalTime, String>>()
        var i = 0
        while (i < text.size) {
            val line = text[i]
            val alone = time.matchEntire(line)
            val inline = if (alone == null) timeAndTitle.matchEntire(line) else null
            val match = alone ?: inline
            val at = match?.let { toTime(it.groupValues[1], it.groupValues[2]) }
            if (at == null) {
                i++
                continue
            }
            val title = if (inline != null) {
                inline.groupValues[3]
            } else {
                text.getOrNull(i + 1)?.takeIf { time.matchEntire(it) == null && timeAndTitle.matchEntire(it) == null }
            }
            if (title != null && title.length > 1) found += at to title.trim()
            i += if (inline != null) 1 else 2
        }
        // Times only go forward: one going back means the schedule went past midnight.
        val programs = mutableListOf<Pair<LocalDateTime, String>>()
        var day = date
        var previous: LocalTime? = null
        for ((at, title) in found) {
            if (previous != null && at < previous) day = day.plusDays(1)
            previous = at
            val start = LocalDateTime.of(day, at)
            if (programs.none { it.first == start && it.second == title }) programs += start to title
        }
        return programs.mapIndexed { index, (start, title) ->
            val end = programs.getOrNull(index + 1)?.first?.takeIf { it > start } ?: start.plusHours(1)
            Program(millis(start), millis(end), title)
        }
    }

    fun millis(at: LocalDateTime): Long = at.atZone(ROME).toInstant().toEpochMilli()

    fun url(date: LocalDate): String = "https://www.radioradicale.it/palinsesto?data=$date"

    private fun toTime(h: String, m: String): LocalTime? {
        val hour = h.toIntOrNull() ?: return null
        val minute = m.toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }

    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "agrave" to "à", "egrave" to "è", "eacute" to "é", "igrave" to "ì", "ograve" to "ò", "ugrave" to "ù",
        "Agrave" to "À", "Egrave" to "È", "Eacute" to "É", "rsquo" to "’", "lsquo" to "‘", "ldquo" to "“",
        "rdquo" to "”", "laquo" to "«", "raquo" to "»", "ndash" to "–", "mdash" to "—", "hellip" to "…",
        "deg" to "°", "euro" to "€",
    )
    private val entity = Regex("""&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);""")

    private fun decode(text: String): String = entity.replace(text) { m ->
        val name = m.groupValues[1]
        when {
            name.startsWith("#x") -> name.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            name.startsWith("#") -> name.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            else -> named[name] ?: m.value
        }
    }
}
