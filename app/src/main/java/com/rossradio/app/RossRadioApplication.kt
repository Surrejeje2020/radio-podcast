package com.rossradio.app

import android.app.Application
import kotlinx.coroutines.launch
import androidx.room.Room
import com.rossradio.app.data.Settings
import com.rossradio.app.data.db.AppDatabase
import com.rossradio.app.data.podcast.Downloads
import com.rossradio.app.work.DailyCheckWorker
import com.rossradio.app.work.Notifications
import com.rossradio.app.data.podcast.FyydApi
import com.rossradio.app.data.podcast.GpodderApi
import com.rossradio.app.data.podcast.ITunesApi
import com.rossradio.app.data.podcast.PodcastIndexApi
import com.rossradio.app.data.podcast.PodcastRepository
import com.rossradio.app.data.radio.RadioBrowserApi
import com.rossradio.app.data.radio.RadioRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Holds the app-wide singletons, shared by the UI and the playback service. */
class RossRadioApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        com.rossradio.app.update.CrashReporter.install(this)
        com.rossradio.app.data.covers.StationCovers.init(this)
        Notifications.createChannels(this)
        com.rossradio.app.alarm.Alarms.init(this)
        DailyCheckWorker.schedule(this)
        com.rossradio.app.schedule.RadioRadicale.init(this)
        com.rossradio.app.schedule.ScheduleMarks.init(this)
        com.rossradio.app.schedule.RecordingService.createChannel(this)
        com.rossradio.app.schedule.ScheduleWorker.schedule(this)
        appScope.launch { runCatching { com.rossradio.app.schedule.RecordingService.recover(this@RossRadioApplication) } }
    }

    val settings: Settings by lazy { Settings(this) }

    /** For work that should finish even if the screen that started it closes (restore, import). */
    val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    val downloads: Downloads by lazy {
        Downloads(this, database.downloadDao(), database.podcastDao(), settings)
    }

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("User-Agent", "RossRadio/${BuildConfig.VERSION_NAME}")
                        .build(),
                )
            }
            .build()
    }

    val database: AppDatabase by lazy {
        Room.databaseBuilder(this, AppDatabase::class.java, "rossradio.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8)
            .build()
    }

    val radio: RadioRepository by lazy {
        RadioRepository(RadioBrowserApi(http), database.stationDao())
    }

    val podcasts: PodcastRepository by lazy {
        PodcastRepository(
            http,
            ITunesApi(http),
            database.podcastDao(),
            downloads,
            otherDirectories = listOf(
                PodcastIndexApi(http) { settings.podcastIndexKey to settings.podcastIndexSecret },
                FyydApi(http),
                GpodderApi(http),
                com.rossradio.app.data.podcast.LibriVoxApi(http),
            ),
            announces = { settings.podcastNotify(it) },
        )
    }
}
