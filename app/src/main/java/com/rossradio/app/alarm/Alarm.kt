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

/** One radio alarm: a time, its days, what it plays and how. */
@Serializable
data class AlarmConfig(
    val id: Int = 1,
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
    /** False: a scheduled start. It only turns the radio on, as if tapped: no alarm sound, no fallback tone. */
    val wakeUp: Boolean = true,
    /** The ring at or before this time (epoch ms) is skipped: "Skip next". */
    val skipUntil: Long = 0L,
) {
    /** When it rings next, in milliseconds, or null when off. A skipped ring is passed over. */
    fun next(now: ZonedDateTime = ZonedDateTime.now()): Long? {
        if (!enabled) return null
        val first = occurrenceAfter(now) ?: return null
        if (first > skipUntil) return first
        return occurrenceAfter(java.time.Instant.ofEpochMilli(first).atZone(now.zone))
    }

    /** The ring being skipped, if "Skip next" is on and it hasn't passed yet. */
    fun skipped(now: ZonedDateTime = ZonedDateTime.now()): Long? {
        if (!enabled) return null
        return occurrenceAfter(now)?.takeIf { it <= skipUntil }
    }

    private fun occurrenceAfter(now: ZonedDateTime): Long? {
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

/** Keeps the alarms and puts each in the system's alarm clock. */
object Alarms {
    private const val PREFS = "alarm"
    private const val KEY_LIST = "alarms"
    private const val KEY_OLD = "config"
    private const val KEY_SCHEDULED = "scheduled_ids"
    private const val KEY_RINGING = "ringing_id"
    private const val REQ_OLD_ALARM = 1
    private const val REQ_SNOOZE = 2
    private const val REQ_BATTERY = 4
    private const val REQ_ALARM_BASE = 1000
    const val SNOOZE_MINUTES = 10
    const val EXTRA_ID = "alarm_id"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSerializer = kotlinx.serialization.builtins.ListSerializer(AlarmConfig.serializer())
    private val _alarms = MutableStateFlow<List<AlarmConfig>>(emptyList())
    val alarms: StateFlow<List<AlarmConfig>> = _alarms.asStateFlow()

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = prefs.getString(KEY_LIST, null)?.let { runCatching { json.decodeFromString(listSerializer, it) }.getOrNull() }
        _alarms.value = list
            // Before there could be several: the one alarm becomes the first of the list.
            ?: prefs.getString(KEY_OLD, null)
                ?.let { runCatching { json.decodeFromString(AlarmConfig.serializer(), it) }.getOrNull() }
                ?.let { listOf(it.copy(id = 1)) }
            ?: emptyList()
    }

    fun get(id: Int): AlarmConfig? = alarms.value.firstOrNull { it.id == id }

    /** A new alarm (not saved yet), off until it's given a time. */
    fun create(): AlarmConfig = AlarmConfig(id = (alarms.value.maxOfOrNull { it.id } ?: 0) + 1)

    fun save(context: Context, config: AlarmConfig) {
        val list = alarms.value
        write(context, if (list.any { it.id == config.id }) list.map { if (it.id == config.id) config else it } else list + config)
    }

    fun delete(context: Context, id: Int) = write(context, alarms.value.filterNot { it.id == id })

    /** Skips the next ring only; the ones after it go on as usual. */
    fun skipNext(context: Context, id: Int, skip: Boolean) {
        val c = get(id) ?: return
        val until = if (skip) c.copy(skipUntil = 0L).next() ?: return else 0L
        save(context, c.copy(skipUntil = until))
    }

    private fun write(context: Context, list: List<AlarmConfig>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LIST, json.encodeToString(listSerializer, list)).apply()
        _alarms.value = list
        schedule(context)
    }

    /** Whether Android lets RossRadio set exact alarms (always, except on some Android 12 phones). */
    fun canSchedule(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** Sets every alarm that is on, clears those that are off or gone, and the evening battery check. */
    fun schedule(context: Context) {
        scheduleAlarms(context)
        com.rossradio.app.widget.SmartWidget.refresh(context)
    }

    private fun scheduleAlarms(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.getString(KEY_SCHEDULED, "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }
        manager.cancel(firePending(context, REQ_OLD_ALARM, null))
        val set = mutableListOf<Int>()
        for (alarm in alarms.value) {
            val fire = firePending(context, REQ_ALARM_BASE + alarm.id, alarm.id)
            val at = alarm.next()
            if (at == null || !canSchedule(context)) {
                manager.cancel(fire)
                continue
            }
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, showPending(context)), fire)
            set += alarm.id
        }
        (previous - set.toSet()).forEach { manager.cancel(firePending(context, REQ_ALARM_BASE + it, it)) }
        prefs.edit().putString(KEY_SCHEDULED, set.joinToString(",")).apply()
        scheduleBatteryCheck(context, manager)
    }

    /** The next ring of an alarm that wakes you (not a scheduled start), or null. */
    fun nextWakeUp(): Long? = alarms.value.filter { it.wakeUp }.mapNotNull { it.next() }.minOrNull()

    /**
     * Nine hours before the next wake-up (about bedtime), checks that the battery will last.
     * Not exact: Android may run it a few minutes late, which is fine.
     */
    private fun scheduleBatteryCheck(context: Context, manager: AlarmManager) {
        val pending = PendingIntent.getBroadcast(
            context, REQ_BATTERY,
            Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_BATTERY_CHECK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val wake = nextWakeUp()
        val at = wake?.minus(BATTERY_CHECK_BEFORE_MS)
        if (at == null || at <= System.currentTimeMillis()) {
            manager.cancel(pending)
            return
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    const val BATTERY_CHECK_BEFORE_MS = 9 * 60 * 60_000L

    /** Which alarm rang last: snooze rings that one again. */
    fun ringing(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_RINGING, -1)

    fun setRinging(context: Context, id: Int) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_RINGING, id).apply()

    fun snooze(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        if (!canSchedule(context)) return
        val at = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L
        manager.setAlarmClock(
            AlarmManager.AlarmClockInfo(at, showPending(context)),
            firePending(context, REQ_SNOOZE, ringing(context), AlarmReceiver.ACTION_SNOOZED),
        )
    }

    private fun firePending(context: Context, code: Int, id: Int?, action: String = AlarmReceiver.ACTION_FIRE) = PendingIntent.getBroadcast(
        context, code,
        Intent(context, AlarmReceiver::class.java).setAction(action).apply { if (id != null) putExtra(EXTRA_ID, id) },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun showPending(context: Context) = PendingIntent.getActivity(
        context, 3,
        Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Rings now: the same as at the set time, for trying it out. */
    fun test(context: Context, id: Int) {
        context.sendBroadcast(
            Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_TEST).putExtra(EXTRA_ID, id),
        )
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
            -> {
                Alarms.schedule(app)
                com.rossradio.app.schedule.ScheduleMarks.schedule(app)
            }
            ACTION_PROGRAM -> com.rossradio.app.schedule.ScheduleMarks.onAlarm(app, intent.getStringExtra(com.rossradio.app.schedule.ScheduleMarks.EXTRA_KEY))
            ACTION_FIRE, ACTION_TEST, ACTION_SNOOZED -> {
                val id = intent.getIntExtra(Alarms.EXTRA_ID, -1)
                // From before there could be several alarms: the first one.
                val c = (if (id >= 0) Alarms.get(id) else Alarms.alarms.value.firstOrNull()) ?: return
                if (intent.action == ACTION_FIRE) {
                    // Off since it was set (or the ring skipped): nothing to do, just set it again.
                    if (!c.enabled) {
                        Alarms.schedule(app)
                        return
                    }
                    // A one-time alarm turns itself off; a repeating one is set for its next day.
                    if (c.days.isEmpty()) Alarms.save(app, c.copy(enabled = false)) else Alarms.schedule(app)
                }
                Alarms.setRinging(app, c.id)
                val what = when {
                    intent.action == ACTION_TEST -> "Test alarm"
                    intent.action == ACTION_SNOOZED -> "Snooze over"
                    c.wakeUp -> "Alarm went off"
                    else -> "Scheduled start"
                }
                AlarmLog.start(app, what + " (%02d:%02d)".format(c.hour, c.minute))
                // Started as a foreground service, which Android allows for alarms: with the
                // app closed, a player that only runs in the background may get no network
                // or be frozen by the system before the station connects.
                val start = Intent(app, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_ALARM)
                    .putExtra(PlaybackService.ARG_ALARM_TARGET, c.target)
                    .putExtra(PlaybackService.ARG_ALARM_VOLUME, c.volume)
                    .putExtra(PlaybackService.ARG_ALARM_FADE, c.fadeIn)
                    .putExtra(PlaybackService.ARG_ALARM_WAKE, c.wakeUp)
                val started = runCatching { ContextCompat.startForegroundService(app, start) }
                started.exceptionOrNull()?.let { AlarmLog.add(app, "Couldn't start the player in the foreground: ${it.javaClass.simpleName}") }
                if (started.isFailure) {
                    send(app, PlaybackService.ACTION_ALARM, Bundle().apply {
                        putString(PlaybackService.ARG_ALARM_TARGET, c.target)
                        putInt(PlaybackService.ARG_ALARM_VOLUME, c.volume)
                        putBoolean(PlaybackService.ARG_ALARM_FADE, c.fadeIn)
                        putBoolean(PlaybackService.ARG_ALARM_WAKE, c.wakeUp)
                    })
                }
            }
            ACTION_BATTERY_CHECK -> BatteryCheck.run(app)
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
        const val ACTION_SNOOZED = "com.rossradio.app.alarm.SNOOZED"
        const val ACTION_BATTERY_CHECK = "com.rossradio.app.alarm.BATTERY_CHECK"
        const val ACTION_PROGRAM = "com.rossradio.app.alarm.PROGRAM"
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
