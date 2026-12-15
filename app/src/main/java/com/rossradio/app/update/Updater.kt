package com.rossradio.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.rossradio.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/** A newer build published on GitHub. */
data class UpdateInfo(val build: Int, val name: String, val notes: String, val apkUrl: String)

/**
 * Checks GitHub for a newer release, downloads its APK and hands it to Android's
 * installer. Every push to main is published as release "build-N", and N is
 * the app's versionCode, so a higher N is a newer app.
 */
class Updater(private val context: Context, private val http: OkHttpClient) {

    @Serializable
    private data class Release(
        val tag_name: String = "",
        val name: String? = null,
        val body: String? = null,
        val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private data class Asset(val name: String = "", val browser_download_url: String = "")

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** The newest release if it is newer than this app, else null. */
    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        val release = http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub HTTP ${r.code}")
            json.decodeFromString<Release>(r.body!!.string())
        }
        val build = release.tag_name.removePrefix("build-").toIntOrNull() ?: return@withContext null
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@withContext null
        if (build <= BuildConfig.VERSION_CODE) return@withContext null
        UpdateInfo(
            build = build,
            name = release.name?.takeIf { it.isNotBlank() } ?: "Build $build",
            notes = release.body.orEmpty()
                .lineSequence()
                .filterNot { it.startsWith("Co-Authored-By") || it.startsWith("Claude-Session") }
                .joinToString("\n")
                .trim(),
            apkUrl = apk.browser_download_url,
        )
    }

    /** Downloads the APK into the cache, reporting progress from 0 to 1. */
    suspend fun download(info: UpdateInfo, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // older downloads
        val file = File(dir, "RossRadio-${info.build}.apk")
        val tmp = File(dir, file.name + ".part")
        http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("empty download")
            val total = body.contentLength()
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0 && done - lastReport > 256 * 1024) {
                            lastReport = done
                            withContext(Dispatchers.Main) { onProgress(done.toFloat() / total) }
                        }
                    }
                }
            }
        }
        if (tmp.length() == 0L) throw IOException("empty download")
        tmp.renameTo(file)
        file
    }

    /** False until the user lets RossRadio install apps; [openInstallPermission] takes them there. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Opens Android's installer on the downloaded APK; the user confirms there. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    companion object {
        const val REPO = "Surrejeje2020/radio-podcast"
    }
}
