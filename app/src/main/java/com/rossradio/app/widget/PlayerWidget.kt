package com.rossradio.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.rossradio.app.MainActivity
import com.rossradio.app.R
import com.rossradio.app.playback.ArtworkProvider
import com.rossradio.app.playback.PlaybackService

/**
 * Home screen widget: cover, what is playing and a play/pause button. The
 * player service pushes changes here; the button talks to the service through
 * a short-lived MediaController, resuming the last item when nothing is loaded.
 */
class PlayerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = render(context)
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_TOGGLE) return
        control(context, goAsync(), null)
    }

    companion object {
        private const val ACTION_TOGGLE = "com.rossradio.app.widget.TOGGLE"
        private const val PREFS = "widget"

        /** Called by the player service whenever what is playing changes. */
        fun update(context: Context, title: String, subtitle: String, artworkUrl: String?, isPlaying: Boolean, mediaId: String?) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("title", title)
                .putString("subtitle", subtitle)
                .putString("art", artworkUrl)
                .putBoolean("playing", isPlaying)
                .apply { if (mediaId != null) putString("id", mediaId) }
                .apply()
            SmartWidget.refresh(context)
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PlayerWidget::class.java))
            if (ids.isEmpty()) return
            val views = render(context)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        /**
         * Talks to the player through a short-lived MediaController: [playId] starts that
         * item (a station, an episode); null toggles play/pause, resuming the last item
         * when nothing is loaded.
         */
        fun control(context: Context, pending: android.content.BroadcastReceiver.PendingResult, playId: String?) {
            val app = context.applicationContext
            val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
            future.addListener({
                runCatching {
                    val c = future.get()
                    when {
                        playId != null -> {
                            // The service resolves the id and resumes where it was left.
                            c.setMediaItem(MediaItem.Builder().setMediaId(playId).build())
                            c.prepare()
                            c.play()
                        }
                        c.isPlaying -> c.pause()
                        c.mediaItemCount > 0 -> {
                            if (c.playbackState == androidx.media3.common.Player.STATE_IDLE) c.prepare()
                            c.play()
                        }
                        else -> lastItemId(app)?.let { id ->
                            c.setMediaItem(MediaItem.Builder().setMediaId(id).build())
                            c.prepare()
                            c.play()
                        }
                    }
                }
                // Give the controller a moment to deliver the command before closing it.
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    MediaController.releaseFuture(future)
                    pending.finish()
                }, 1_000)
            }, ContextCompat.getMainExecutor(app))
        }

        fun lastItemId(context: Context): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("id", null)

        private fun render(context: Context): RemoteViews {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val views = RemoteViews(context.packageName, R.layout.widget_player)
            val title = prefs.getString("title", null)
            views.setTextViewText(R.id.widget_title, title ?: context.getString(R.string.app_name))
            views.setTextViewText(
                R.id.widget_subtitle,
                prefs.getString("subtitle", null)?.takeIf { it.isNotBlank() } ?: if (title == null) "Tap play to start" else "",
            )
            val stored = prefs.getString("art", null)
            val art = if (stored?.startsWith("content:") == true) android.net.Uri.parse(stored) else ArtworkProvider.uriFor(stored)
            if (art != null) views.setImageViewUri(R.id.widget_art, art) else views.setImageViewResource(R.id.widget_art, R.mipmap.ic_launcher)
            val playing = prefs.getBoolean("playing", false)
            views.setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)

            val toggle = PendingIntent.getBroadcast(
                context, 0,
                Intent(context, PlayerWidget::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_play, toggle)
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            return views
        }
    }
}
