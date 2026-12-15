package com.rossradio.app.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.rossradio.app.MainActivity
import com.rossradio.app.R

object Notifications {
    const val CHANNEL_DOWNLOADS = "downloads"
    const val CHANNEL_NEW_EPISODES = "new_episodes"
    const val CHANNEL_ALARM = "alarm"
    private const val ID_NEW_EPISODES = 2001

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARM, "Radio alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Stop or snooze the radio alarm"
                setSound(null, null)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DOWNLOADS, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress of episodes being downloaded"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_NEW_EPISODES, "New episodes", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Daily summary of new episodes from the podcasts you follow"
            },
        )
    }

    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** One notification listing new episodes as "Podcast: Episode". */
    fun showNewEpisodes(context: Context, items: List<Pair<String, String>>) {
        if (items.isEmpty() || !canNotify(context)) return
        val title = if (items.size == 1) "New episode" else "${items.size} new episodes"
        val style = NotificationCompat.InboxStyle()
        items.take(6).forEach { (podcast, episode) -> style.addLine("$podcast: $episode") }
        if (items.size > 6) style.setSummaryText("and ${items.size - 6} more")
        val notification = NotificationCompat.Builder(context, CHANNEL_NEW_EPISODES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(items.first().let { "${it.first}: ${it.second}" })
            .setStyle(style)
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_NEW_EPISODES, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }
}
