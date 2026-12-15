package com.rossradio.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User choices kept on the phone. */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("rossradio", Context.MODE_PRIVATE)

    private val _autoDeleteDays = MutableStateFlow(prefs.getInt(KEY_AUTO_DELETE, 15))
    /** Downloads older than this many days are removed; 0 keeps them. */
    val autoDeleteDays: StateFlow<Int> = _autoDeleteDays.asStateFlow()

    private val _dailyCheck = MutableStateFlow(prefs.getBoolean(KEY_DAILY_CHECK, true))
    /** Check followed podcasts every morning and notify about new episodes. */
    val dailyCheck: StateFlow<Boolean> = _dailyCheck.asStateFlow()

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

    private companion object {
        const val KEY_AUTO_DELETE = "auto_delete_days"
        const val KEY_DAILY_CHECK = "daily_check"
        const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
        const val KEY_PI_KEY = "podcastindex_key"
        const val KEY_PI_SECRET = "podcastindex_secret"
    }
}
