package com.rossradio.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.rossradio.app.MainActivity
import com.rossradio.app.R
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.alarm.Alarms
import com.rossradio.app.data.covers.StationCovers
import com.rossradio.app.data.radio.Station
import com.rossradio.app.playback.ArtworkProvider
import com.rossradio.app.playback.Media
import com.rossradio.app.schedule.RadioRadicale
import com.rossradio.app.schedule.RecordingService
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The 2x2 widget: four pages (player, favourite stations, Radio Radicale, next alarm)
 * switched with the dots at the bottom. It also switches by itself when something
 * happens: recording → Radio Radicale, playing → player, evening before an alarm →
 * alarm. A page you pick stays until the situation changes again.
 */
class SmartWidget : AppWidgetProvider() {

    enum class Page { Player, Stations, Radicale, Alarm }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        app(context).appScope.launch {
            runCatching { render(context) }
            pending.finish()
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val edit = prefs(context).edit()
        appWidgetIds.forEach { edit.remove("page_$it").remove("sig_$it") }
        edit.apply()
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_PAGE -> {
                val id = intent.getIntExtra(EXTRA_WIDGET, -1)
                val page = intent.getIntExtra(EXTRA_PAGE, 0)
                // Chosen by hand: kept until the situation changes.
                prefs(context).edit().putInt("page_$id", page).putString("sig_$id", autoPage(context)?.name ?: NONE).apply()
                refresh(context)
            }
            ACTION_PLAY -> PlayerWidget.control(context, goAsync(), intent.getStringExtra(EXTRA_MEDIA))
            ACTION_TOGGLE -> PlayerWidget.control(context, goAsync(), null)
            ACTION_SKIP -> {
                Alarms.init(context)
                Alarms.skipNext(context, intent.getIntExtra(EXTRA_ALARM, -1), intent.getBooleanExtra(EXTRA_SKIP, true))
                refresh(context)
            }
        }
    }

    companion object {
        private const val PREFS = "smart_widget"
        private const val NONE = "none"
        private const val ACTION_PAGE = "com.rossradio.app.widget.PAGE"
        private const val ACTION_PLAY = "com.rossradio.app.widget.PLAY"
        private const val ACTION_TOGGLE = "com.rossradio.app.widget.SMART_TOGGLE"
        private const val ACTION_SKIP = "com.rossradio.app.widget.SKIP"
        private const val EXTRA_WIDGET = "widget"
        private const val EXTRA_PAGE = "page"
        private const val EXTRA_MEDIA = "media"
        private const val EXTRA_ALARM = "alarm"
        private const val EXTRA_SKIP = "skip"
        private const val EVENING_FROM = 19
        private const val ALARM_WITHIN_MS = 14 * 60 * 60_000L
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")

        private fun app(context: Context) = context.applicationContext as RossRadioApplication
        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** Redraws every copy of the widget; cheap to call when anything it shows changes. */
        fun refresh(context: Context) {
            val app = app(context)
            if (AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, SmartWidget::class.java)).isEmpty()) return
            app.appScope.launch { runCatching { render(app) } }
        }

        /** The page the situation asks for, if any. */
        private fun autoPage(context: Context): Page? {
            if (RecordingService.active.value.isNotEmpty()) return Page.Radicale
            if (context.getSharedPreferences("widget", Context.MODE_PRIVATE).getBoolean("playing", false)) return Page.Player
            Alarms.init(context)
            val wake = Alarms.nextWakeUp()
            val hour = java.time.LocalTime.now().hour
            if (wake != null && hour >= EVENING_FROM && wake - System.currentTimeMillis() < ALARM_WITHIN_MS) return Page.Alarm
            return null
        }

        private suspend fun render(context: Context) {
            val app = app(context)
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, SmartWidget::class.java))
            if (ids.isEmpty()) return
            val auto = autoPage(app)
            val sig = auto?.name ?: NONE
            val playerPrefs = app.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val favorites = runCatching { app.radio.favoritesNow().take(4) }.getOrDefault(emptyList())
            RadioRadicale.init(app)
            val radicale = runCatching { RadioRadicale.station(app) }.getOrNull()
            Alarms.init(app)
            for (id in ids) {
                val prefs = prefs(app)
                var page = Page.entries.getOrNull(prefs.getInt("page_$id", -1))
                if (prefs.getString("sig_$id", null) != sig) {
                    // Something happened (or ended): the situation picks the page.
                    page = auto ?: page
                    prefs.edit().putString("sig_$id", sig).apply { if (page != null) putInt("page_$id", page.ordinal) }.apply()
                }
                val shown = page ?: Page.Player
                val views = RemoteViews(app.packageName, R.layout.widget_smart)
                listOf(R.id.w_page_player, R.id.w_page_stations, R.id.w_page_rr, R.id.w_page_alarm).forEachIndexed { i, v ->
                    views.setViewVisibility(v, if (i == shown.ordinal) View.VISIBLE else View.GONE)
                }
                listOf(R.id.w_dot0, R.id.w_dot1, R.id.w_dot2, R.id.w_dot3).forEachIndexed { i, v ->
                    views.setImageViewResource(v, if (i == shown.ordinal) R.drawable.widget_dot_on else R.drawable.widget_dot_off)
                }
                listOf(R.id.w_dotbox0, R.id.w_dotbox1, R.id.w_dotbox2, R.id.w_dotbox3).forEachIndexed { i, v ->
                    views.setOnClickPendingIntent(
                        v,
                        broadcast(app, id * 32 + i, Intent(app, SmartWidget::class.java).setAction(ACTION_PAGE).putExtra(EXTRA_WIDGET, id).putExtra(EXTRA_PAGE, i)),
                    )
                }
                when (shown) {
                    Page.Player -> player(app, views, id, playerPrefs)
                    Page.Stations -> stations(app, views, id, favorites, playerPrefs.getString("id", null), playerPrefs.getBoolean("playing", false))
                    Page.Radicale -> radicale(app, views, id, radicale)
                    Page.Alarm -> alarm(app, views, id)
                }
                manager.updateAppWidget(id, views)
            }
        }

        private fun player(context: Context, views: RemoteViews, id: Int, prefs: android.content.SharedPreferences) {
            val title = prefs.getString("title", null)
            views.setTextViewText(R.id.w_title, title ?: context.getString(R.string.app_name))
            views.setTextViewText(R.id.w_subtitle, prefs.getString("subtitle", null)?.takeIf { it.isNotBlank() } ?: if (title == null) "Tap play to start" else "")
            val stored = prefs.getString("art", null)
            val art = if (stored?.startsWith("content:") == true) android.net.Uri.parse(stored) else ArtworkProvider.uriFor(stored)
            if (art != null) views.setImageViewUri(R.id.w_art, art) else views.setImageViewResource(R.id.w_art, R.mipmap.ic_launcher)
            views.setImageViewResource(R.id.w_play, if (prefs.getBoolean("playing", false)) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
            views.setOnClickPendingIntent(R.id.w_play, broadcast(context, id * 32 + 8, Intent(context, SmartWidget::class.java).setAction(ACTION_TOGGLE)))
            views.setOnClickPendingIntent(R.id.w_art, openApp(context, id * 32 + 9, null))
        }

        private fun stations(context: Context, views: RemoteViews, id: Int, favorites: List<Station>, currentId: String?, playing: Boolean) {
            val tiles = listOf(R.id.w_st0, R.id.w_st1, R.id.w_st2, R.id.w_st3)
            views.setViewVisibility(R.id.w_st_empty, if (favorites.isEmpty()) View.VISIBLE else View.GONE)
            tiles.forEachIndexed { i, v ->
                val station = favorites.getOrNull(i)
                if (station == null) {
                    views.setViewVisibility(v, if (favorites.isEmpty()) View.GONE else View.INVISIBLE)
                    return@forEachIndexed
                }
                views.setViewVisibility(v, View.VISIBLE)
                val art = ArtworkProvider.uriFor(StationCovers.get(station.uuid) ?: station.faviconUrl)
                if (art != null) views.setImageViewUri(v, art) else views.setImageViewResource(v, R.drawable.ic_shortcut_station)
                val mediaId = Media.RADIO_PREFIX + station.uuid
                val current = currentId == mediaId
                views.setInt(v, "setBackgroundResource", if (current && playing) R.drawable.widget_tile_on else R.drawable.widget_tile_bg)
                views.setContentDescription(v, station.name)
                // The station playing now: a tap pauses it; another one starts it.
                val intent = if (current && playing) Intent(context, SmartWidget::class.java).setAction(ACTION_TOGGLE)
                else Intent(context, SmartWidget::class.java).setAction(ACTION_PLAY).putExtra(EXTRA_MEDIA, mediaId)
                views.setOnClickPendingIntent(v, broadcast(context, id * 32 + 10 + i, intent))
            }
        }

        private fun radicale(context: Context, views: RemoteViews, id: Int, station: Station?) {
            val now = System.currentTimeMillis()
            val recording = RecordingService.active.value
            views.setViewVisibility(R.id.w_rr_rec, if (recording.isNotEmpty()) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.w_rr_rec_text, if (recording.isNotEmpty()) View.VISIBLE else View.GONE)
            val onAir = RadioRadicale.onAir(now)
            val next = RadioRadicale.upcoming(3, now).firstOrNull { it.start > now }
            when {
                recording.isNotEmpty() -> {
                    views.setTextViewText(R.id.w_rr_label, "RECORDING")
                    views.setTextViewText(R.id.w_rr_now, recording.first().title)
                }
                onAir != null -> {
                    views.setTextViewText(R.id.w_rr_label, "ON AIR")
                    views.setTextViewText(R.id.w_rr_now, onAir.title)
                }
                else -> {
                    views.setTextViewText(R.id.w_rr_label, "")
                    views.setTextViewText(R.id.w_rr_now, "Open the app to load today's schedule")
                }
            }
            views.setTextViewText(R.id.w_rr_next, next?.let { "Next " + clock(it.start) + " " + it.title } ?: "")
            val playerPrefs = context.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val mediaId = station?.let { Media.RADIO_PREFIX + it.uuid }
            val playingIt = mediaId != null && playerPrefs.getString("id", null) == mediaId && playerPrefs.getBoolean("playing", false)
            views.setImageViewResource(R.id.w_rr_play, if (playingIt) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
            val action = when {
                playingIt -> broadcast(context, id * 32 + 16, Intent(context, SmartWidget::class.java).setAction(ACTION_TOGGLE))
                mediaId != null -> broadcast(context, id * 32 + 16, Intent(context, SmartWidget::class.java).setAction(ACTION_PLAY).putExtra(EXTRA_MEDIA, mediaId))
                else -> openApp(context, id * 32 + 16, null)
            }
            views.setOnClickPendingIntent(R.id.w_rr_play, action)
            views.setOnClickPendingIntent(R.id.w_page_rr, openApp(context, id * 32 + 17, null))
        }

        private fun alarm(context: Context, views: RemoteViews, id: Int) {
            // The soonest ring, also when it has been skipped (then it can be undone).
            val soonest = Alarms.alarms.value.mapNotNull { c -> (c.skipped() ?: c.next())?.let { c to it } }.minByOrNull { it.second }
            views.setOnClickPendingIntent(R.id.w_page_alarm, openApp(context, id * 32 + 18, MainActivity.ACTION_OPEN_ALARM))
            if (soonest == null) {
                views.setTextViewText(R.id.w_al_day, "")
                views.setTextViewText(R.id.w_al_time, "--:--")
                views.setTextViewText(R.id.w_al_station, "No alarm set")
                views.setViewVisibility(R.id.w_al_skip, View.GONE)
                return
            }
            val (c, at) = soonest
            val skipped = c.skipped() != null
            val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
            val today = LocalDate.now()
            val day = when (time.toLocalDate()) {
                today -> "Today"
                today.plusDays(1) -> "Tomorrow"
                else -> time.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
            }
            views.setTextViewText(R.id.w_al_day, if (skipped) "$day · skipped" else day)
            views.setTextViewText(R.id.w_al_time, time.format(TIME))
            views.setTextViewText(R.id.w_al_station, (if (c.wakeUp) "⏰ " else "▶ ") + c.targetTitle.ifBlank { "Radio" })
            views.setViewVisibility(R.id.w_al_skip, View.VISIBLE)
            views.setTextViewText(R.id.w_al_skip, if (skipped) "Undo skip" else "Skip next")
            views.setOnClickPendingIntent(
                R.id.w_al_skip,
                broadcast(context, id * 32 + 19, Intent(context, SmartWidget::class.java).setAction(ACTION_SKIP).putExtra(EXTRA_ALARM, c.id).putExtra(EXTRA_SKIP, !skipped)),
            )
        }

        private fun clock(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(TIME)

        private fun broadcast(context: Context, code: Int, intent: Intent) =
            PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun openApp(context: Context, code: Int, action: String?) = PendingIntent.getActivity(
            context, code,
            Intent(context, MainActivity::class.java).apply { if (action != null) setAction(action) }.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
