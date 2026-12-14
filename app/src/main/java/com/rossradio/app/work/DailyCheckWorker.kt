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
import java.time.Duration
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
        if (!app.settings.dailyCheck.value) return Result.success()
        val newEpisodes = runCatching { app.podcasts.refreshSubscriptions(maxAgeMs = 0) }.getOrDefault(emptyList())
        Notifications.showNewEpisodes(applicationContext, newEpisodes)
        return Result.success()
    }

    companion object {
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
