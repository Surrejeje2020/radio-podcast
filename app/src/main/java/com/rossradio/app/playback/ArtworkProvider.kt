package com.rossradio.app.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.rossradio.app.RossRadioApplication
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

/**
 * Android Auto shows browse artwork only from content:// URIs. This provider
 * downloads a cover once into the cache and serves it read-only.
 */
class ArtworkProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/*"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val url = uri.getQueryParameter(PARAM_URL)
            ?.takeIf { it.startsWith("https://") || it.startsWith("http://") || it.startsWith("file:") }
            ?: throw FileNotFoundException("No picture address")
        val ctx = context ?: throw FileNotFoundException("No context")
        if (url.startsWith("file:")) {
            // Only covers the user picked, never any other file of the app.
            val covers = File(ctx.filesDir, "covers").canonicalFile
            val file = File(Uri.parse(url).path ?: "").canonicalFile
            if (file.parentFile != covers || !file.exists()) throw FileNotFoundException("No such cover")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val dir = File(ctx.cacheDir, "artwork").apply { mkdirs() }
        val file = File(dir, sha1(url))
        if (!file.exists() || file.length() == 0L) {
            val http = (ctx.applicationContext as RossRadioApplication).http
            val tmp = File(dir, file.name + ".tmp")
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw FileNotFoundException("HTTP ${response.code}")
                    val body = response.body ?: throw FileNotFoundException("Empty picture")
                    if (body.contentLength() > MAX_BYTES) throw FileNotFoundException("Picture too large")
                    tmp.outputStream().use { out -> body.byteStream().copyTo(out) }
                }
                tmp.renameTo(file)
            } catch (e: Exception) {
                tmp.delete()
                throw FileNotFoundException(e.message ?: "Download failed")
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val AUTHORITY = "com.rossradio.app.artwork"
        private const val PARAM_URL = "u"
        private const val MAX_BYTES = 5L * 1024 * 1024

        /** content:// address for a web picture, or null when there is none. */
        fun uriFor(url: String?): Uri? {
            if (url.isNullOrBlank() || !(url.startsWith("http") || url.startsWith("file:"))) return null
            return Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("art")
                .appendQueryParameter(PARAM_URL, url)
                .build()
        }

        private fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
