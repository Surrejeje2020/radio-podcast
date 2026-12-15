package com.rossradio.app.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rossradio.app.data.db.DayTotal
import com.rossradio.app.data.db.ListeningEntity
import com.rossradio.app.ui.theme.ubuntu
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** One bar: a day, or a month for the longer periods. */
data class StatsBar(val label: String, val detail: String, val radio: Long, val podcast: Long) {
    val total get() = radio + podcast
}

/** Days for 7 and 30 days, months for this year and all time (at most the last 24). */
fun buildBars(period: StatsPeriod, rows: List<DayTotal>, today: LocalDate = LocalDate.now()): List<StatsBar> {
    fun sums(list: List<DayTotal>) =
        list.filter { it.kind == ListeningEntity.RADIO }.sumOf { it.seconds } to
            list.filter { it.kind == ListeningEntity.PODCAST }.sumOf { it.seconds }
    return when (period) {
        StatsPeriod.Week, StatsPeriod.Month -> {
            val byDay = rows.groupBy { it.day }
            val from = LocalDate.ofEpochDay(period.fromDay(today))
            generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.map { d ->
                val (r, p) = sums(byDay[d.toEpochDay()].orEmpty())
                StatsBar(
                    label = if (period == StatsPeriod.Week) d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) else d.dayOfMonth.toString(),
                    detail = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + " " + d.dayOfMonth + " " +
                        d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                    radio = r,
                    podcast = p,
                )
            }.toList()
        }
        StatsPeriod.Year, StatsPeriod.All -> {
            val byMonth = rows.groupBy { YearMonth.from(LocalDate.ofEpochDay(it.day)) }
            val now = YearMonth.from(today)
            val first = if (period == StatsPeriod.Year) YearMonth.of(today.year, 1)
            else byMonth.keys.minOrNull()?.let { maxOf(it, now.minusMonths(23)) } ?: now
            generateSequence(first) { it.plusMonths(1) }.takeWhile { !it.isAfter(now) }.map { m ->
                val (r, p) = sums(byMonth[m].orEmpty())
                StatsBar(
                    label = m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                    detail = m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + m.year,
                    radio = r,
                    podcast = p,
                )
            }.toList()
        }
    }
}

/**
 * Listening time per day (or month) as bars. Tap a bar for its time, split
 * between radio and podcasts; tap it again to go back to the average.
 */
@Composable
fun StatsChart(bars: List<StatsBar>, perMonth: Boolean, modifier: Modifier = Modifier) {
    var selected by remember(bars.size, perMonth) { mutableStateOf<Int?>(null) }
    val max = bars.maxOfOrNull { it.total } ?: 0
    val color = MaterialTheme.colorScheme.primary
    val baseline = MaterialTheme.ubuntu.hairline
    val grid = MaterialTheme.colorScheme.outlineVariant
    val unit = if (perMonth) "month" else "day"

    Column(modifier = modifier) {
        val pick = selected?.let { bars.getOrNull(it) }
        Text(
            if (pick != null) "${pick.detail} · ${formatListening(pick.total)}" else "Average per $unit",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            if (pick != null) {
                "Radio ${formatListening(pick.radio)} · Podcasts ${formatListening(pick.podcast)}"
            } else {
                formatListening(if (bars.isEmpty()) 0 else bars.sumOf { it.total } / bars.size)
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Box {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .semantics {
                        contentDescription = "Listening per $unit, highest " + formatListening(max)
                    }
                    .pointerInput(bars) {
                        detectTapGestures { offset ->
                            if (bars.isEmpty()) return@detectTapGestures
                            val i = (offset.x / (size.width.toFloat() / bars.size)).toInt().coerceIn(0, bars.size - 1)
                            selected = if (selected == i) null else i
                        }
                    },
            ) {
                if (bars.isEmpty()) return@Canvas
                val top = 14.dp.toPx()
                val chartHeight = size.height - top
                // A faint line at the top value, labelled above it.
                drawLine(grid, Offset(0f, top), Offset(size.width, top), strokeWidth = 1.dp.toPx())
                val slot = size.width / bars.size
                val gap = 2.dp.toPx().coerceAtMost(slot / 3)
                val radius = 4.dp.toPx().coerceAtMost((slot - gap) / 2)
                bars.forEachIndexed { i, bar ->
                    if (bar.total <= 0 || max <= 0) return@forEachIndexed
                    val h = (chartHeight * bar.total / max).coerceAtLeast(2.dp.toPx())
                    val left = i * slot + gap / 2
                    val right = (i + 1) * slot - gap / 2
                    val path = Path().apply {
                        addRoundRect(
                            RoundRect(
                                left = left, top = size.height - h, right = right, bottom = size.height,
                                topLeftCornerRadius = CornerRadius(radius), topRightCornerRadius = CornerRadius(radius),
                                bottomLeftCornerRadius = CornerRadius.Zero, bottomRightCornerRadius = CornerRadius.Zero,
                            ),
                        )
                    }
                    val dim = selected != null && selected != i
                    drawPath(path, color.copy(alpha = if (dim) 0.35f else 1f))
                }
                drawLine(baseline, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            }
            if (max > 0) {
                Text(
                    formatListening(max),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
        // A few labels under the bars: all of them for a week, else first, middle and last.
        if (bars.isNotEmpty()) {
            val shown = if (bars.size <= 12) bars.indices.toSet() else setOf(0, bars.size / 2, bars.size - 1)
            Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                bars.forEachIndexed { i, bar ->
                    Text(
                        if (i in shown) bar.label else "",
                        fontSize = 10.sp,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                        color = if (selected == i) MaterialTheme.ubuntu.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
