package com.rossradio.app.alarm

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.rossradio.app.R
import com.rossradio.app.work.Notifications

/**
 * The evening before an alarm (nine hours ahead): if the battery is low and the phone
 * isn't charging, a notification says to plug it in, so the alarm still rings.
 */
object BatteryCheck {
    private const val LOW_PERCENT = 30
    private const val NOTIFICATION_ID = 2003

    fun run(context: Context) {
        Alarms.init(context)
        val wake = Alarms.nextWakeUp()
        // Set the check for the following alarm.
        Alarms.schedule(context)
        if (wake == null || wake - System.currentTimeMillis() > Alarms.BATTERY_CHECK_BEFORE_MS + 30 * 60_000L) return
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        if (level < 0 || scale <= 0 || plugged) return
        val percent = level * 100 / scale
        AlarmLog.add(context, "Battery check: $percent%")
        if (percent >= LOW_PERCENT || !Notifications.canNotify(context)) return
        val time = java.time.Instant.ofEpochMilli(wake).atZone(java.time.ZoneId.systemDefault())
        val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_ALARM_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Battery at $percent%: charge the phone")
            .setContentText("The radio alarm rings at %02d:%02d. Plug it in so it lasts until then.".format(time.hour, time.minute))
            .setContentIntent(Notifications.openApp(context))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }
}
