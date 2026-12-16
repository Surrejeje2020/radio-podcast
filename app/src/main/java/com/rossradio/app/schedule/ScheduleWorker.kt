package com.rossradio.app.schedule

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Every few hours reads today's and tomorrow's schedule, so programmes you always want
 * ("Sempre") are ticked even if you don't open the app. Only while there are such rules.
 */
class ScheduleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        ScheduleMarks.init(app)
        RadioRadicale.init(app)
        if (ScheduleMarks.rules.value.isEmpty()) return Result.success()
        RadioRadicale.station(app)
        val today = LocalDate.now(ScheduleParser.ROME)
        for (day in listOf(today, today.plusDays(1))) RadioRadicale.fetch(app, day)
        ScheduleMarks.schedule(app)
        return Result.success()
    }

    companion object {
        private const val NAME = "rr-schedule"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ScheduleWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
