package com.rossradio.app.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.rossradio.app.R
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.db.DownloadEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Downloads one episode's audio file into the app's storage. */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val app = context.applicationContext as RossRadioApplication
    private val episodeId = inputData.getString(KEY_EPISODE_ID).orEmpty()
    private val notificationId = 3000 + (episodeId.hashCode() and 0xFFF)
    private var title = "Episode"

    override suspend fun doWork(): Result {
        val dao = app.database.downloadDao()
        val episode = app.podcasts.episode(episodeId) ?: return Result.failure()
        title = episode.title
        val downloads = app.downloads
        val ext = episode.audioUrl.substringBefore('?').substringAfterLast('.', "mp3").take(4).lowercase()
            .takeIf { it.matches(Regex("[a-z0-9]{2,4}")) } ?: "mp3"
        val part = File(downloads.dir, "$episodeId.part")
        val target = File(downloads.dir, "$episodeId.$ext")

        runCatching { setForeground(foregroundInfo(0, 0)) }
        dao.upsert(DownloadEntity(episodeId = episodeId, state = DownloadEntity.RUNNING))

        return try {
            withContext(Dispatchers.IO) {
                app.http.newCall(Request.Builder().url(episode.audioUrl).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Empty response")
                    val total = body.contentLength().coerceAtLeast(0)
                    var done = 0L
                    var lastUpdate = 0L
                    part.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (isStopped) throw CancellationException("Stopped")
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate > 700) {
                                    lastUpdate = now
                                    dao.progress(episodeId, done, total)
                                    runCatching { setForeground(foregroundInfo(done, total)) }
                                }
                            }
                        }
                    }
                    if (!part.renameTo(target)) throw IOException("Couldn't save the file")
                    dao.upsert(
                        DownloadEntity(
                            episodeId = episodeId,
                            state = DownloadEntity.DONE,
                            bytesDone = target.length(),
                            bytesTotal = target.length(),
                            filePath = target.absolutePath,
                            downloadedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (e: Exception) {
            part.delete()
            if (runAttemptCount < 2) {
                dao.upsert(DownloadEntity(episodeId = episodeId, state = DownloadEntity.QUEUED))
                Result.retry()
            } else {
                dao.upsert(DownloadEntity(episodeId = episodeId, state = DownloadEntity.FAILED))
                Result.failure()
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, 0)

    private fun foregroundInfo(done: Long, total: Long): ForegroundInfo {
        val percent = if (total > 0) (done * 100 / total).toInt() else 0
        val notification = NotificationCompat.Builder(applicationContext, Notifications.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Downloading")
            .setContentText(title)
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(Notifications.openApp(applicationContext))
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val KEY_EPISODE_ID = "episodeId"
    }
}
