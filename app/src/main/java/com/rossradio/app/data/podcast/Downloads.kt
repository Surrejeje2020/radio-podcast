package com.rossradio.app.data.podcast

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.rossradio.app.data.Settings
import com.rossradio.app.data.db.DownloadDao
import com.rossradio.app.data.db.DownloadEntity
import com.rossradio.app.data.db.PodcastDao
import com.rossradio.app.work.DownloadWorker
import kotlinx.coroutines.flow.Flow
import java.io.File

/** Saves episodes on the phone for offline listening, and removes them again. */
class Downloads(
    private val context: Context,
    private val dao: DownloadDao,
    private val podcastDao: PodcastDao,
    private val settings: Settings,
) {
    val totalBytes: Flow<Long> = dao.totalBytes()

    val dir: File get() = File(context.filesDir, "episodes").apply { mkdirs() }

    fun enqueue(episodeId: String) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_EPISODE_ID to episodeId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(episodeId), ExistingWorkPolicy.KEEP, request)
    }

    suspend fun markQueued(episodeId: String) {
        dao.upsert(DownloadEntity(episodeId = episodeId, state = DownloadEntity.QUEUED))
    }

    /** Stops a download in progress, or deletes a finished one. */
    suspend fun remove(episodeId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(episodeId))
        dao.get(episodeId)?.filePath?.let { File(it).delete() }
        File(dir, "$episodeId.part").delete()
        dao.delete(episodeId)
    }

    suspend fun removeAll() {
        dao.done().filterNot { isRecording(it.episodeId) }.forEach { remove(it.episodeId) }
    }

    /** The saved file, when the episode is fully downloaded and still on disk. */
    suspend fun fileFor(episodeId: String): File? {
        val d = dao.get(episodeId) ?: return null
        if (d.state != DownloadEntity.DONE) return null
        return d.filePath?.let(::File)?.takeIf { it.exists() }
    }

    /**
     * Removes finished episodes and downloads older than the chosen number of
     * days. [keep] is an episode not to touch (the one playing right now).
     */
    suspend fun cleanUp(keep: String? = null) {
        podcastDao.finishedDownloadIds().filter { it != keep }.forEach { remove(it) }
        // Each podcast may have its own number of days; otherwise the general setting.
        val general = settings.autoDeleteDays.value
        val now = System.currentTimeMillis()
        podcastDao.finishedDownloads().forEach { d ->
            val days = settings.podcastDeleteDays(d.feedUrl) ?: general
            if (days > 0 && d.episodeId != keep && (d.downloadedAt ?: Long.MAX_VALUE) < now - days * 24L * 60 * 60 * 1000) {
                remove(d.episodeId)
            }
        }
    }

    private fun workName(episodeId: String) = "download-$episodeId"

    companion object {
        const val TAG = "episode-download"

        /** Programmes recorded from the radio: kept when listened to, removed only by age or by hand. */
        fun isRecording(episodeId: String) = episodeId.startsWith("rec-")
    }
}
