package com.rossradio.app.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import com.rossradio.app.alarm.AlarmLog
import com.rossradio.app.alarm.AlarmReceiver
import com.rossradio.app.playback.Media
import com.rossradio.app.playback.PlaybackService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
enum class MarkAction { LISTEN, RECORD }

/** A programme you ticked: listen to it (the radio turns on) or record it. */
@Serializable
data class Mark(
    val key: String,
    val title: String,
    val start: Long,
    val end: Long,
    val action: MarkAction,
    /** Alarm request code, unique per mark. */
    val code: Int,
    /** Added by an "always" rule rather than by hand. */
    val fromRule: Boolean = false,
) {
    /** When it acts: the radio a little before the start, the recording with a margin. */
    val fireAt: Long get() = start - if (action == MarkAction.LISTEN) ScheduleMarks.LISTEN_EARLY_MS else ScheduleMarks.RECORD_EARLY_MS
    val recordUntil: Long get() = end + ScheduleMarks.RECORD_LATE_MS
}

/** "Always": every time a programme with this title is in the schedule. */
@Serializable
data class Rule(val title: String, val action: MarkAction)

/** The ticked programmes and "always" rules, and their alarms. */
object ScheduleMarks {
    const val LISTEN_EARLY_MS = 2 * 60_000L
    const val RECORD_EARLY_MS = 5 * 60_000L
    const val RECORD_LATE_MS = 10 * 60_000L
    const val EXTRA_KEY = "mark_key"
    private const val PREFS = "rr_marks"
    private const val KEY_MARKS = "marks"
    private const val KEY_RULES = "rules"
    private const val KEY_SCHEDULED = "scheduled_codes"
    private const val CODE_BASE = 5000

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _marks = MutableStateFlow<List<Mark>>(emptyList())
    val marks: StateFlow<List<Mark>> = _marks.asStateFlow()
    private val _rules = MutableStateFlow<List<Rule>>(emptyList())
    val rules: StateFlow<List<Rule>> = _rules.asStateFlow()
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _marks.value = prefs.getString(KEY_MARKS, null)
            ?.let { runCatching { json.decodeFromString(ListSerializer(Mark.serializer()), it) }.getOrNull() }.orEmpty()
        _rules.value = prefs.getString(KEY_RULES, null)
            ?.let { runCatching { json.decodeFromString(ListSerializer(Rule.serializer()), it) }.getOrNull() }.orEmpty()
        loaded = true
    }

    fun markFor(program: Program): Mark? = marks.value.firstOrNull { it.key == program.key }

    fun ruleFor(title: String): Rule? = rules.value.firstOrNull { same(it.title, title) }

    /**
     * Ticks [program] to listen or record (null: untick). With [always], every programme with
     * the same title gets the same, today and on the days to come.
     */
    fun set(context: Context, program: Program, action: MarkAction?, always: Boolean) {
        init(context)
        val others = rules.value.filterNot { same(it.title, program.title) }
        saveRules(context, if (always && action != null) others + Rule(program.title, action) else others)
        val now = System.currentTimeMillis()
        // No longer recording it: stop the recording in progress.
        if (action != MarkAction.RECORD) RecordingService.stop(context, program.key)
        var list = marks.value.filterNot { it.key == program.key }
        // Untick or change "always": its other days follow.
        if (action == null || !always) list = list.filterNot { it.fromRule && same(it.title, program.title) }
        if (action != null && program.end > now) {
            val mark = Mark(program.key, program.title, program.start, program.end, action, nextCode(list))
            list = list + mark
            // Already on air: act now rather than wait for tomorrow.
            if (mark.fireAt <= now) fire(context, mark)
        }
        saveMarks(context, list)
        if (always && action != null) applyRules(context, RadioRadicale.days.value.values.flatten())
        schedule(context)
    }

    /** Adds marks for the programmes that match an "always" rule. */
    fun applyRules(context: Context, programs: List<Program>) {
        init(context)
        if (rules.value.isEmpty()) return
        val now = System.currentTimeMillis()
        var list = marks.value
        for (program in programs) {
            if (program.fireAtFor(MarkAction.LISTEN) <= now) continue
            val rule = ruleFor(program.title) ?: continue
            if (list.any { it.key == program.key }) continue
            list = list + Mark(program.key, program.title, program.start, program.end, rule.action, nextCode(list), fromRule = true)
        }
        if (list != marks.value) {
            saveMarks(context, list)
            schedule(context)
        }
    }

    private fun Program.fireAtFor(action: MarkAction) =
        start - if (action == MarkAction.LISTEN) LISTEN_EARLY_MS else RECORD_EARLY_MS

    /** Sets an exact alarm for each mark still to come, clears the rest, forgets old marks. */
    fun schedule(context: Context) {
        init(context)
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val kept = marks.value.filter { it.end > now - 60 * 60_000L }
        if (kept.size != marks.value.size) saveMarks(context, kept)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val before = prefs.getString(KEY_SCHEDULED, "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toSet()
        val set = mutableSetOf<Int>()
        for (mark in kept) {
            if (mark.fireAt <= now) continue
            val pending = pending(context, mark.code, mark.key)
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
            if (exact) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, mark.fireAt, pending)
            else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, mark.fireAt, pending)
            set += mark.code
        }
        (before - set).forEach { manager.cancel(pending(context, it, null)) }
        prefs.edit().putString(KEY_SCHEDULED, set.joinToString(",")).apply()
    }

    /** The alarm for a mark went off. */
    fun onAlarm(context: Context, key: String?) {
        init(context)
        val mark = marks.value.firstOrNull { it.key == key } ?: return
        if (mark.end <= System.currentTimeMillis()) return
        fire(context, mark)
    }

    private fun fire(context: Context, mark: Mark) {
        val app = context.applicationContext
        when (mark.action) {
            MarkAction.LISTEN -> {
                AlarmLog.start(app, "Radio Radicale: ${mark.title}")
                val uuid = app.getSharedPreferences("rr_schedule", Context.MODE_PRIVATE).getString("station_uuid", null)
                val start = Intent(app, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_ALARM)
                    .putExtra(PlaybackService.ARG_ALARM_TARGET, uuid?.let { Media.RADIO_PREFIX + it })
                    .putExtra(PlaybackService.ARG_ALARM_VOLUME, -1)
                    .putExtra(PlaybackService.ARG_ALARM_FADE, false)
                    .putExtra(PlaybackService.ARG_ALARM_WAKE, false)
                runCatching { ContextCompat.startForegroundService(app, start) }
                    .exceptionOrNull()?.let { AlarmLog.add(app, "Couldn't start the radio: ${it.javaClass.simpleName}") }
            }
            MarkAction.RECORD -> RecordingService.start(app, mark.key, mark.title, mark.recordUntil)
        }
    }

    private fun pending(context: Context, code: Int, key: String?) = PendingIntent.getBroadcast(
        context, code,
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_PROGRAM).apply { if (key != null) putExtra(EXTRA_KEY, key) },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun nextCode(list: List<Mark>): Int {
        val used = list.map { it.code }.toSet()
        return (CODE_BASE until CODE_BASE + 1000).first { it !in used }
    }

    private fun saveMarks(context: Context, list: List<Mark>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MARKS, json.encodeToString(ListSerializer(Mark.serializer()), list)).apply()
        _marks.value = list
    }

    private fun saveRules(context: Context, list: List<Rule>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_RULES, json.encodeToString(ListSerializer(Rule.serializer()), list)).apply()
        _rules.value = list
    }

    /** Same programme title, ignoring case and spaces. */
    fun same(a: String, b: String): Boolean = norm(a) == norm(b)

    private fun norm(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim()
}
