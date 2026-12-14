package com.rossradio.app

import android.app.Application
import androidx.room.Room
import com.rossradio.app.data.db.AppDatabase
import com.rossradio.app.data.podcast.ITunesApi
import com.rossradio.app.data.podcast.PodcastRepository
import com.rossradio.app.data.radio.RadioBrowserApi
import com.rossradio.app.data.radio.RadioRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Holds the app-wide singletons, shared by the UI and the playback service. */
class RossRadioApplication : Application() {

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
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
    }

    val radio: RadioRepository by lazy {
        RadioRepository(RadioBrowserApi(http), database.stationDao())
    }

    val podcasts: PodcastRepository by lazy {
        PodcastRepository(http, ITunesApi(http), database.podcastDao())
    }
}
