package com.rossradio.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User choices kept on the phone. */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("rossradio", Context.MODE_PRIVATE)
    private val perPodcast = context.getSharedPreferences(PODCAST_PREFS, Context.MODE_PRIVATE)

    /** Whether the daily check announces new episodes of this podcast. */
    fun podcastNotify(feedUrl: String): Boolean = perPodcast.getBoolean("notify:$feedUrl", true)

    fun setPodcastNotify(feedUrl: String, enabled: Boolean) =
        perPodcast.edit().putBoolean("notify:$feedUrl", enabled).apply()

    /** Whether the next episode of this podcast plays by itself when one ends. */
    fun podcastAutoNext(feedUrl: String): Boolean = perPodcast.getBoolean("autonext:$feedUrl", com.rossradio.app.data.podcast.isAudiobook(feedUrl))

    fun setPodcastAutoNext(feedUrl: String, enabled: Boolean) =
        perPodcast.edit().putBoolean("autonext:$feedUrl", enabled).apply()

    /** This podcast's own auto-delete days, or null to use the general setting. */
    fun podcastDeleteDays(feedUrl: String): Int? =
        perPodcast.getInt("delete:$feedUrl", -1).takeIf { it >= 0 }

    fun setPodcastDeleteDays(feedUrl: String, days: Int?) =
        perPodcast.edit().apply { if (days == null) remove("delete:$feedUrl") else putInt("delete:$feedUrl", days) }.apply()

    /** Re-reads the values after a restore. */
    fun reload() {
        _autoDeleteDays.value = prefs.getInt(KEY_AUTO_DELETE, 15)
        _dailyCheck.value = prefs.getBoolean(KEY_DAILY_CHECK, true)
        _weeklySummary.value = prefs.getBoolean(KEY_WEEKLY_SUMMARY, true)
        _systemColors.value = prefs.getBoolean(KEY_SYSTEM_COLORS, false)
        _newsFeeds.value = readNewsFeeds()
        _resumeOnHeadphones.value = prefs.getBoolean(KEY_RESUME_HEADPHONES, true)
        _rewindAfterSleep.value = prefs.getBoolean(KEY_REWIND_AFTER_SLEEP, true)
        _autoSleep.value = prefs.getBoolean(KEY_AUTO_SLEEP, true)
        _autoSleepFrom.value = prefs.getInt(KEY_AUTO_SLEEP_FROM, 23)
        _autoSleepMinutes.value = prefs.getInt(KEY_AUTO_SLEEP_MINUTES, 30)
    }

    private val _resumeOnHeadphones = MutableStateFlow(prefs.getBoolean(KEY_RESUME_HEADPHONES, true))
    /** Plugging the headphones back in carries on what unplugging them paused. */
    val resumeOnHeadphones: StateFlow<Boolean> = _resumeOnHeadphones.asStateFlow()

    fun setResumeOnHeadphones(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_RESUME_HEADPHONES, enabled).apply()
        _resumeOnHeadphones.value = enabled
    }

    private val _rewindAfterSleep = MutableStateFlow(prefs.getBoolean(KEY_REWIND_AFTER_SLEEP, true))
    /** When the sleep timer stops an episode, it goes back a few minutes: you were probably asleep. */
    val rewindAfterSleep: StateFlow<Boolean> = _rewindAfterSleep.asStateFlow()

    fun setRewindAfterSleep(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REWIND_AFTER_SLEEP, enabled).apply()
        _rewindAfterSleep.value = enabled
    }

    private val _autoSleep = MutableStateFlow(prefs.getBoolean(KEY_AUTO_SLEEP, true))
    /** At night, pressing play starts the sleep timer by itself. */
    val autoSleep: StateFlow<Boolean> = _autoSleep.asStateFlow()

    private val _autoSleepFrom = MutableStateFlow(prefs.getInt(KEY_AUTO_SLEEP_FROM, 23))
    /** From this hour until [AUTO_SLEEP_UNTIL] in the morning. */
    val autoSleepFrom: StateFlow<Int> = _autoSleepFrom.asStateFlow()

    private val _autoSleepMinutes = MutableStateFlow(prefs.getInt(KEY_AUTO_SLEEP_MINUTES, 30))
    val autoSleepMinutes: StateFlow<Int> = _autoSleepMinutes.asStateFlow()

    fun setAutoSleep(enabled: Boolean, fromHour: Int = autoSleepFrom.value, minutes: Int = autoSleepMinutes.value) {
        prefs.edit().putBoolean(KEY_AUTO_SLEEP, enabled).putInt(KEY_AUTO_SLEEP_FROM, fromHour)
            .putInt(KEY_AUTO_SLEEP_MINUTES, minutes).apply()
        _autoSleep.value = enabled
        _autoSleepFrom.value = fromHour
        _autoSleepMinutes.value = minutes
    }

    /** Whether it is night now for the automatic sleep timer. */
    fun isAutoSleepTime(hour: Int = java.time.LocalTime.now().hour): Boolean {
        val from = autoSleepFrom.value
        return if (from <= AUTO_SLEEP_UNTIL) hour in from until AUTO_SLEEP_UNTIL else hour >= from || hour < AUTO_SLEEP_UNTIL
    }

    private fun readNewsFeeds(): List<String> =
        prefs.getString(KEY_NEWS_FEEDS, null).orEmpty().lines().filter { it.isNotBlank() }

    private val _newsFeeds = MutableStateFlow(readNewsFeeds())
    /** "My news": the podcasts it plays, in order. */
    val newsFeeds: StateFlow<List<String>> = _newsFeeds.asStateFlow()

    fun setNewsFeeds(feeds: List<String>) {
        val clean = feeds.distinct()
        prefs.edit().putString(KEY_NEWS_FEEDS, clean.joinToString("\n")).apply()
        _newsFeeds.value = clean
    }

    private val _systemColors = MutableStateFlow(prefs.getBoolean(KEY_SYSTEM_COLORS, false))
    /** Use the wallpaper colours of Android 12+ instead of RossRadio's own. */
    val systemColors: StateFlow<Boolean> = _systemColors.asStateFlow()

    fun setSystemColors(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SYSTEM_COLORS, enabled).apply()
        _systemColors.value = enabled
    }

    private val _autoDeleteDays = MutableStateFlow(prefs.getInt(KEY_AUTO_DELETE, 15))
    /** Downloads older than this many days are removed; 0 keeps them. */
    val autoDeleteDays: StateFlow<Int> = _autoDeleteDays.asStateFlow()

    private val _dailyCheck = MutableStateFlow(prefs.getBoolean(KEY_DAILY_CHECK, true))
    /** Check followed podcasts every morning and notify about new episodes. */
    val dailyCheck: StateFlow<Boolean> = _dailyCheck.asStateFlow()

    private val _weeklySummary = MutableStateFlow(prefs.getBoolean(KEY_WEEKLY_SUMMARY, true))
    /** A Monday morning notification with last week's listening. */
    val weeklySummary: StateFlow<Boolean> = _weeklySummary.asStateFlow()

    fun setWeeklySummary(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEEKLY_SUMMARY, enabled).apply()
        _weeklySummary.value = enabled
    }

    /** Monday (epoch day) of the last week a summary went out for. */
    var weeklySummarySentFor: Long
        get() = prefs.getLong(KEY_WEEKLY_SENT, 0L)
        set(value) = prefs.edit().putLong(KEY_WEEKLY_SENT, value).apply()

    var askedForNotifications: Boolean
        get() = prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        set(value) = prefs.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, value).apply()

    /** Podcast Index credentials the user registered for; blank means not used. */
    var podcastIndexKey: String
        get() = prefs.getString(KEY_PI_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PI_KEY, value.trim()).apply()

    var podcastIndexSecret: String
        get() = prefs.getString(KEY_PI_SECRET, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_PI_SECRET, value.trim()).apply()

    fun setAutoDeleteDays(days: Int) {
        prefs.edit().putInt(KEY_AUTO_DELETE, days).apply()
        _autoDeleteDays.value = days
    }

    fun setDailyCheck(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DAILY_CHECK, enabled).apply()
        _dailyCheck.value = enabled
    }

    companion object {
        const val PODCAST_PREFS = "podcast_settings"
        private const val KEY_SYSTEM_COLORS = "system_colors"
        private const val KEY_NEWS_FEEDS = "news_feeds"
        private const val KEY_AUTO_DELETE = "auto_delete_days"
        private const val KEY_DAILY_CHECK = "daily_check"
        private const val KEY_WEEKLY_SUMMARY = "weekly_summary"
        private const val KEY_WEEKLY_SENT = "weekly_summary_sent"
        private const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
        private const val KEY_PI_KEY = "podcastindex_key"
        private const val KEY_PI_SECRET = "podcastindex_secret"
        private const val KEY_RESUME_HEADPHONES = "resume_on_headphones"
        private const val KEY_REWIND_AFTER_SLEEP = "rewind_after_sleep"
        private const val KEY_AUTO_SLEEP = "auto_sleep"
        private const val KEY_AUTO_SLEEP_FROM = "auto_sleep_from"
        private const val KEY_AUTO_SLEEP_MINUTES = "auto_sleep_minutes"
        const val AUTO_SLEEP_UNTIL = 5
    }
}
