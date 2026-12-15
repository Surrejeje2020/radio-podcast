package com.rossradio.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.rossradio.app.MainActivity
import com.rossradio.app.playback.PlaybackService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.ZonedDateTime

/** The radio alarm's settings. */
@Serializable
data class AlarmConfig(
    val enabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 0,
    /** Days it rings, 1 = Monday … 7 = Sunday. Empty: once, then it turns off. */
    val days: Set<Int> = setOf(1, 2, 3, 4, 5),
    /** "radio:<station id>" or [TARGET_NEWS]; null plays the last station. */
    val target: String? = null,
    val targetTitle: String = "",
    /** Media volume while it rings, in percent of the maximum. */
    val volume: Int = 50,
    val fadeIn: Boolean = true,
) {
    /** When it rings next, in milliseconds, or null when off. */
    fun next(now: ZonedDateTime = ZonedDateTime.now()): Long? {
        if (!enabled) return null
        var t = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!t.isAfter(now)) t = t.plusDays(1)
        if (days.isNotEmpty()) {
            repeat(7) {
                if (t.dayOfWeek.value in days) return t.toInstant().toEpochMilli()
                t = t.plusDays(1)
            }
            return null
        }
        return t.toInstant().toEpochMilli()
    }

    companion object {
        const val TARGET_NEWS = "news:mine"
        val dayNames = DayOfWeek.entries
    }
}

/** Keeps the alarm's settings and puts it in the system's alarm clock. */
object Alarms {
    private const val PREFS = "alarm"
    private const val KEY = "config"
    private const val REQ_ALARM = 1
    private const val REQ_SNOOZE = 2
    const val SNOOZE_MINUTES = 10

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _config = MutableStateFlow(AlarmConfig())
    val config: StateFlow<AlarmConfig> = _config.asStateFlow()

    fun init(context: Context) {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        _config.value = raw?.let { runCatching { json.decodeFromString(AlarmConfig.serializer(), it) }.getOrNull() } ?: AlarmConfig()
    }

    fun save(context: Context, config: AlarmConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, json.encodeToString(AlarmConfig.serializer(), config)).apply()
        _config.value = config
        schedule(context)
    }

    /** Whether Android lets RossRadio set exact alarms (always, except on some Android 12 phones). */
    fun canSchedule(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val fire = firePending(context, REQ_ALARM)
        val at = config.value.next()
        if (at == null || !canSchedule(context)) {
            manager.cancel(fire)
            return
        }
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, showPending(context)), fire)
    }

    fun snooze(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        if (!canSchedule(context)) return
        val at = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, showPending(context)), firePending(context, REQ_SNOOZE))
    }

    fun cancelSnooze(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(firePending(context, REQ_SNOOZE))
    }

    private fun firePending(context: Context, code: Int) = PendingIntent.getBroadcast(
        context, code,
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun showPending(context: Context) = PendingIntent.getActivity(
        context, 3,
        Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Rings now: the same as at the set time, for trying it out. */
    fun test(context: Context) {
        context.sendBroadcast(Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_TEST))
    }
}

/**
 * Wakes up at the set time and asks the player to start the alarm; also handles
 * the notification's Stop and Snooze, and sets the alarm again after a restart.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        Alarms.init(app)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> Alarms.schedule(app)
            ACTION_FIRE, ACTION_TEST -> {
                if (intent.action == ACTION_FIRE) {
                    val c = Alarms.config.value
                    // A one-time alarm turns itself off; a repeating one is set for its next day.
                    if (c.days.isEmpty()) Alarms.save(app, c.copy(enabled = false)) else Alarms.schedule(app)
                }
                val c = Alarms.config.value
                AlarmLog.start(app, if (intent.action == ACTION_TEST) "Test alarm" else "Alarm went off")
                // Started as a foreground service, which Android allows for alarms: with the
                // app closed, a player that only runs in the background may get no network
                // or be frozen by the system before the station connects.
                val start = Intent(app, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_ALARM)
                    .putExtra(PlaybackService.ARG_ALARM_TARGET, c.target)
                    .putExtra(PlaybackService.ARG_ALARM_VOLUME, c.volume)
                    .putExtra(PlaybackService.ARG_ALARM_FADE, c.fadeIn)
                val started = runCatching { ContextCompat.startForegroundService(app, start) }
                started.exceptionOrNull()?.let { AlarmLog.add(app, "Couldn't start the player in the foreground: ${it.javaClass.simpleName}") }
                if (started.isFailure) {
                    send(app, PlaybackService.ACTION_ALARM, Bundle().apply {
                        putString(PlaybackService.ARG_ALARM_TARGET, c.target)
                        putInt(PlaybackService.ARG_ALARM_VOLUME, c.volume)
                        putBoolean(PlaybackService.ARG_ALARM_FADE, c.fadeIn)
                    })
                }
            }
            ACTION_STOP -> send(app, PlaybackService.ACTION_ALARM_STOP, Bundle.EMPTY)
            ACTION_SNOOZE -> {
                Alarms.snooze(app)
                send(app, PlaybackService.ACTION_ALARM_STOP, Bundle.EMPTY)
            }
        }
    }

    /**
     * Sends [action] to the player. For the alarm itself the connection stays
     * open until the sound starts (at most ~50 s), so the player is not closed
     * while the station connects.
     */
    private fun send(context: Context, action: String, args: Bundle) {
        val pending = goAsync()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        var done = false
        fun finish() {
            if (done) return
            done = true
            MediaController.releaseFuture(future)
            pending.finish()
        }
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull()
            if (controller == null) {
                finish()
                return@addListener
            }
            controller.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
            if (action != PlaybackService.ACTION_ALARM) {
                main.postDelayed({ finish() }, 1_000)
                return@addListener
            }
            controller.addListener(object : androidx.media3.common.Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    // Playing: the player now keeps itself running.
                    if (isPlaying) main.postDelayed({ finish() }, 2_000)
                }
            })
            main.postDelayed({ finish() }, 50_000)
        }, ContextCompat.getMainExecutor(context))
    }

    companion object {
        const val ACTION_FIRE = "com.rossradio.app.alarm.FIRE"
        const val ACTION_TEST = "com.rossradio.app.alarm.TEST"
        const val ACTION_STOP = "com.rossradio.app.alarm.STOP"
        const val ACTION_SNOOZE = "com.rossradio.app.alarm.SNOOZE"
    }
}

/** What happened at the last alarm, step by step, shown on the alarm screen. */
object AlarmLog {
    private const val PREFS = "alarm_log"
    private const val KEY = "lines"

    fun start(context: Context, what: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, line(what)).apply()
    }

    fun add(context: Context, what: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lines = (prefs.getString(KEY, "").orEmpty().lines().filter { it.isNotBlank() } + line(what)).takeLast(40)
        prefs.edit().putString(KEY, lines.joinToString("\n")).apply()
    }

    fun read(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()

    private fun line(what: String): String =
        java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm:ss")) + "  " + what
}
