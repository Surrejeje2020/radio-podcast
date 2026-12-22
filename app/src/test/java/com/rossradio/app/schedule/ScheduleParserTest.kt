package com.rossradio.app.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ScheduleParserTest {
    private val date = LocalDate.of(2026, 12, 16)

    // Built like the page in the screenshot of 16/12/2026: a table of times and titles,
    // with the site's header, menu and calendar around it.
    private val page = """
        <html><head><script>var t = "12:00";</script><style>.x{}</style></head><body>
        <div class="top"><a href="#">ORA IN ONDA</a></div>
        <ul class="menu"><li>PALINSESTO</li><li>RIASCOLTA</li></ul>
        <h1>Palinsesto di Mercoled&igrave; 16 Dicembre 2026</h1>
        <table>
          <thead><tr><th>ORA</th><th>TRASMISSIONE/RUBRICA</th></tr></thead>
          <tbody>
            <tr><td><span>06:15</span></td><td><a href="/x">Fortezza Italia a cura di Andrea Billau</a></td></tr>
            <tr><td>06:45</td><td>Rassegna di geopolitica a cura di Lorenzo Rendi</td></tr>
            <tr><td>07:10</td><td>Spazio Transnazionale, a cura di Francesco De Leo</td></tr>
            <tr><td>08:30</td><td>Diretta Commissioni Difesa di Camera e Senato nell&rsquo;ambito dell&#8217;esame del Documento Programmatico</td></tr>
            <tr><td>13:30</td><td>Notiziario</td></tr>
            <tr><td>23:30</td><td>MO visto da Gerusalemme, a cura di Roberta Jannuzzi con Fiamma Nirenstein</td></tr>
            <tr><td>00:00</td><td>Rassegna stampa Internazionale a cura di David Carretta</td></tr>
            <tr><td>00:25</td><td>Presentazione del libro di Bruno Vespa &quot;Storia della Seconda Repubblica&quot;</td></tr>
          </tbody>
        </table>
        <div class="calendar"><span>Lu</span><span>Ma</span><span>14</span><span>15</span><span>16</span></div>
        </body></html>
    """.trimIndent()

    private fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ScheduleParser.ROME).toLocalDateTime().toString()

    @Test
    fun readsTimesAndTitles() {
        val programs = ScheduleParser.parse(page, date)
        assertEquals(8, programs.size)
        assertEquals("2026-12-16T06:15", local(programs[0].start))
        assertEquals("Fortezza Italia a cura di Andrea Billau", programs[0].title)
        assertEquals("2026-12-16T06:45", local(programs[0].end))
        assertEquals("Diretta Commissioni Difesa di Camera e Senato nell’ambito dell’esame del Documento Programmatico", programs[3].title)
    }

    @Test
    fun afterMidnightIsTheNextDay() {
        val programs = ScheduleParser.parse(page, date)
        assertEquals("2026-12-17T00:00", local(programs[6].start))
        assertEquals("2026-12-17T00:25", local(programs[7].start))
        // The last one gets an hour.
        assertEquals("2026-12-17T01:25", local(programs[7].end))
        assertEquals("Presentazione del libro di Bruno Vespa \"Storia della Seconda Repubblica\"", programs[7].title)
    }

    @Test
    fun timeAndTitleOnOneLine() {
        val html = "<h2>Palinsesto di oggi</h2><p>06:15 Fortezza Italia</p><p>07.10 Spazio Transnazionale</p>"
        val programs = ScheduleParser.parse(html, date)
        assertEquals(listOf("Fortezza Italia", "Spazio Transnazionale"), programs.map { it.title })
    }

    @Test
    fun recognisesTheRobotCheck() {
        val challenge = "<html><head><base href=\"https://www.google.com/recaptcha/challengepage/\"></head></html>"
        assertTrue(ScheduleParser.isChallenge(challenge))
        assertFalse(ScheduleParser.isChallenge(page))
        assertTrue(ScheduleParser.parse(challenge, date).isEmpty())
    }

    @Test
    fun readsTheDayFromTheHeading() {
        assertEquals(date, ScheduleParser.headerDate(page))
    }

    @Test
    fun askedForTomorrowButGotTodayKeepsToday() {
        val (day, programs) = ScheduleParser.parseAny(page, date.plusDays(1))!!
        assertEquals(date, day)
        assertEquals("2026-12-16T06:15", local(programs.first().start))
    }
}
