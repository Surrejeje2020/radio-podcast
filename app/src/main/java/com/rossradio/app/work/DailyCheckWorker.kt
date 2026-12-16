package com.rossradio.app.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.db.ListeningEntity
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Once a day: checks the podcasts you follow, notifies about new episodes and
 * removes old or finished downloads.
 */
class DailyCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as RossRadioApplication
        runCatching { app.downloads.cleanUp() }
        runCatching { weeklySummary(app) }
        if (!app.settings.dailyCheck.value) return Result.success()
        val newEpisodes = runCatching { app.podcasts.refreshSubscriptions(maxAgeMs = 0) }.getOrDefault(emptyList())
        Notifications.showNewEpisodes(applicationContext, newEpisodes)
        return Result.success()
    }

    /** On the first run of a new week (normally Monday at 8:00), sums up the week before. */
    private suspend fun weeklySummary(app: RossRadioApplication) {
        val settings = app.settings
        val thisMonday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay()
        if (settings.weeklySummarySentFor == thisMonday) return
        settings.weeklySummarySentFor = thisMonday
        if (!settings.weeklySummary.value) return
        val dao = app.database.listeningDao()
        val week = dao.totalsBetween(thisMonday - 7, thisMonday)
        val total = week.sumOf { it.seconds }
        if (total < 60) return
        val before = dao.totalsBetween(thisMonday - 14, thisMonday - 7).sumOf { it.seconds }
        val radio = week.filter { it.kind == ListeningEntity.RADIO }
        val podcasts = week.filter { it.kind == ListeningEntity.PODCAST }
        val lines = buildList {
            radio.firstOrNull()?.let { add("Top station: ${it.title} · ${formatMinutes(it.seconds)}") }
            podcasts.firstOrNull()?.let { add("Top podcast: ${it.title} · ${formatMinutes(it.seconds)}") }
            add("Radio ${formatMinutes(radio.sumOf { it.seconds })} · Podcasts ${formatMinutes(podcasts.sumOf { it.seconds })}")
            if (before >= 60) {
                val change = ((total - before) * 100 / before).toInt()
                add(
                    when {
                        change > 0 -> "$change% more than the week before"
                        change < 0 -> "${-change}% less than the week before"
                        else -> "Same as the week before"
                    },
                )
            }
        }
        Notifications.showWeeklySummary(applicationContext, "Last week: ${formatMinutes(total)} of listening", lines)
    }

    companion object {
        fun formatMinutes(seconds: Long): String {
            val minutes = seconds / 60
            return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
        }

        private const val NAME = "daily-check"
        private val CHECK_TIME: LocalTime = LocalTime.of(8, 0)

        /** Runs every day around 8:00. Kept even when notifications are off, for the cleanup. */
        fun schedule(context: Context) {
            val now = LocalDateTime.now()
            var next = now.toLocalDate().atTime(CHECK_TIME)
            if (!next.isAfter(now)) next = next.plusDays(1)
            val request = PeriodicWorkRequestBuilder<DailyCheckWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
