package com.rossradio.app.schedule

import org.junit.Assert.assertEquals
import org.junit.Test

class TimelineTest {
    private fun p(startMin: Long, endMin: Long, title: String) = Program(startMin * 60_000, endMin * 60_000, title)

    @Test
    fun overlappingDaysGiveOneProgrammeOnAir() {
        // An earlier read had "Spazio" running until 13:30; today's has "Camera" from 9:30.
        val days = mapOf(
            "a" to listOf(p(430, 810, "Spazio")),
            "b" to listOf(p(570, 810, "Camera"), p(810, 900, "Notiziario")),
        )
        val line = RadioRadicale.timeline(days)
        assertEquals(listOf("Spazio", "Camera", "Notiziario"), line.map { it.title })
        assertEquals(570 * 60_000L, line[0].end)
        val at = 759 * 60_000L // 12:39
        assertEquals(listOf("Camera"), line.filter { at >= it.start && at < it.end }.map { it.title })
    }
}
