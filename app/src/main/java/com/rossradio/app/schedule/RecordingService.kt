package com.rossradio.app.schedule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.rossradio.app.R
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.alarm.AlarmLog
import com.rossradio.app.data.db.DownloadEntity
import com.rossradio.app.data.db.EpisodeEntity
import com.rossradio.app.data.db.PodcastEntity
import com.rossradio.app.work.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A recording in progress, shown in the Library while it runs. */
data class ActiveRecording(val key: String, val title: String, val startedAt: Long, val until: Long)

/**
 * Records Radio Radicale in the background without playing it: the stream is saved to a
 * file as it comes, then added to the "Recordings" as an episode. Several can run at once
 * (two programmes one after the other overlap by their margins).
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = mutableMapOf<String, Job>()
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START || jobs.isNotEmpty()) startInForeground()
        when (intent?.action) {
            ACTION_STOP -> intent.getStringExtra(EXTRA_KEY)?.let { stop(it) } ?: jobs.keys.toList().forEach { stop(it) }
            ACTION_START -> {
                val key = intent.getStringExtra(EXTRA_KEY)
                val title = intent.getStringExtra(EXTRA_TITLE)
                val until = intent.getLongExtra(EXTRA_UNTIL, 0L)
                if (key != null && title != null && until > System.currentTimeMillis() && key !in jobs) record(key, title, until)
            }
        }
        if (jobs.isEmpty()) {
            _active.value = emptyList()
            finishIfIdle()
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type) }
            .exceptionOrNull()?.let { AlarmLog.add(this, "Couldn't start recording: ${it.javaClass.simpleName}") }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RossRadio:recording")
                .apply { setReferenceCounted(false); acquire(6 * 60 * 60_000L) }
        }
    }

    private fun record(key: String, title: String, until: Long) {
        val startedAt = System.currentTimeMillis()
        _active.value = _active.value + ActiveRecording(key, title, startedAt, until)
        refreshNotification()
        com.rossradio.app.widget.SmartWidget.refresh(this)
        jobs[key] = scope.launch {
          try {
            val app = application as RossRadioApplication
            val station = RadioRadicale.station(app)
            if (station == null) {
                AlarmLog.add(app, "Recording \"$title\": Radio Radicale not found")
            } else {
                val id = "rec-" + startedAt
                val part = File(app.downloads.dir, "$id.part")
                var extension = "mp3"
                val client = app.http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
                val url = runCatching { resolve(client, station.streamUrl) }.getOrDefault(station.streamUrl)
                FileOutputStream(part, true).use { out ->
                    // Keep going until the end, reconnecting if the network drops.
                    while (isActive && System.currentTimeMillis() < until) {
                        runCatching {
                            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                                val type = response.header("Content-Type").orEmpty()
                                if ("aac" in type || "mp4" in type) extension = "aac"
                                val input = response.body?.byteStream() ?: return@use
                                val buffer = ByteArray(16 * 1024)
                                while (isActive && System.currentTimeMillis() < until) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                }
                            }
                        }
                        // Stopped while waiting: carry on to saving what was recorded.
                        if (isActive && System.currentTimeMillis() < until) runCatching { delay(3_000) }
                    }
                }
                withContext(kotlinx.coroutines.NonCancellable) { save(app, id, title, part, extension, startedAt, station.faviconUrl) }
            }
          } finally {
            // Also after Stop: a stopped (cancelled) recording must still tidy up,
            // or its notification and "Recording now" stay forever.
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                jobs.remove(key)
                _active.value = _active.value.filterNot { it.key == key }
                refreshNotification()
                com.rossradio.app.widget.SmartWidget.refresh(this@RecordingService)
                finishIfIdle()
            }
          }
        }
    }

    /** Playlists (.pls / .m3u) point to the real stream: follow them. */
    private fun resolve(client: okhttp3.OkHttpClient, url: String): String {
        val lower = url.lowercase().substringBefore('?')
        if (!lower.endsWith(".pls") && !lower.endsWith(".m3u") && !lower.endsWith(".m3u8")) return url
        val text = client.newCall(Request.Builder().url(url).build()).execute().use { it.body?.string().orEmpty() }
        return text.lines().map { it.trim().substringAfter('=', it.trim()) }.firstOrNull { it.startsWith("http") } ?: url
    }

    private suspend fun save(app: RossRadioApplication, id: String, title: String, part: File, extension: String, startedAt: Long, artwork: String?) {
        if (!part.exists() || part.length() < 16 * 1024) {
            part.delete()
            AlarmLog.add(app, "Recording \"$title\": nothing received")
            return
        }
        val file = File(part.parentFile, "$id.$extension")
        part.renameTo(file)
        val now = System.currentTimeMillis()
        val dao = app.database.podcastDao()
        val existing = dao.podcastNow(FEED)
        dao.upsertPodcast(
            PodcastEntity(
                feedUrl = FEED,
                title = "Radio Radicale – Recordings",
                author = "Radio Radicale",
                artworkUrl = existing?.artworkUrl ?: artwork,
                description = "Programmes recorded from the Radio Radicale schedule",
                subscribedAt = null,
                lastRefreshedAt = now,
            ),
        )
        val day = SimpleDateFormat("EEE d MMM, HH:mm", Locale.getDefault()).format(Date(startedAt))
        dao.insertEpisodes(
            listOf(
                EpisodeEntity(
                    id = id,
                    feedUrl = FEED,
                    guid = id,
                    title = title,
                    audioUrl = android.net.Uri.fromFile(file).toString(),
                    mimeType = if (extension == "aac") "audio/aac" else "audio/mpeg",
                    publishedAt = startedAt,
                    durationMs = now - startedAt,
                    description = "Recorded $day",
                    artworkUrl = existing?.artworkUrl ?: artwork,
                ),
            ),
        )
        app.database.downloadDao().upsert(
            DownloadEntity(episodeId = id, state = DownloadEntity.DONE, bytesDone = file.length(), bytesTotal = file.length(), filePath = file.path, downloadedAt = now),
        )
        AlarmLog.add(app, "Recorded \"$title\" (${(now - startedAt) / 60_000} min)")
    }

    private fun stop(key: String) {
        val job = jobs[key]
        if (job == null || !job.isActive) {
            // Nothing running behind it any more: just clear what is shown.
            jobs.remove(key)
            _active.value = _active.value.filterNot { it.key == key }
            refreshNotification()
            return
        }
        job.cancel()
    }

    private fun finishIfIdle() {
        if (jobs.isNotEmpty()) return
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun refreshNotification() {
        if (jobs.isEmpty() && _active.value.isEmpty()) return
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }
    }

    private fun notification(): Notification {
        createChannel(this)
        val now = _active.value
        val stop = PendingIntent.getService(
            this, 0, Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val until = now.maxOfOrNull { it.until }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Recording Radio Radicale")
            .setContentText(now.joinToString(" · ") { it.title }.ifBlank { "Starting…" })
            .apply { if (until != null) setSubText("until " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(until))) }
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(Notifications.openApp(this))
            .addAction(0, "Stop", stop)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    companion object {
        const val FEED = "rossradio:recordings"
        const val CHANNEL = "recordings"
        private const val NOTIFICATION_ID = 2004
        private const val ACTION_START = "com.rossradio.app.record.START"
        private const val ACTION_STOP = "com.rossradio.app.record.STOP"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_UNTIL = "until"

        private val _active = MutableStateFlow<List<ActiveRecording>>(emptyList())
        /** Recordings running right now. */
        val active: StateFlow<List<ActiveRecording>> = _active.asStateFlow()

        fun start(context: Context, key: String, title: String, until: Long) {
            val intent = Intent(context, RecordingService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_KEY, key).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_UNTIL, until)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .exceptionOrNull()?.let { AlarmLog.add(context, "Couldn't start recording \"$title\": ${it.javaClass.simpleName}") }
        }

        fun stop(context: Context, key: String) {
            if (active.value.none { it.key == key }) return
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_KEY, key))
        }

        fun createChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Recordings", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "While a programme is being recorded"
                },
            )
        }
    }
}
