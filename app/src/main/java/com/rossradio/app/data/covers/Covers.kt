package com.rossradio.app.data.covers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** Pictures the user picks from the gallery, saved square in the app's "covers" folder. */
object CoverImages {

    /** Copies [picture] as a square JPEG of at most 800 px and returns the new file. */
    suspend fun save(context: Context, picture: Uri): File = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(picture)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 800) sample *= 2
        val bitmap = resolver.openInputStream(picture)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("unreadable picture")
        val side = minOf(bitmap.width, bitmap.height)
        var square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        if (side > 800) square = Bitmap.createScaledBitmap(square, 800, 800, true)
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        val file = File(dir, "cover-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        file
    }

    fun delete(url: String?) {
        if (url != null && url.startsWith("file:")) Uri.parse(url).path?.let { File(it).delete() }
    }
}

/**
 * Covers chosen for radio stations, by station id. Kept apart from the station
 * data, which comes fresh from the directory on every search.
 */
object StationCovers {
    private const val PREFS = "station_covers"
    private var prefs: android.content.SharedPreferences? = null
    private val _covers = MutableStateFlow<Map<String, String>>(emptyMap())
    val covers: StateFlow<Map<String, String>> = _covers.asStateFlow()

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        _covers.value = p.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    }

    fun get(uuid: String): String? = _covers.value[uuid]

    suspend fun set(context: Context, uuid: String, picture: Uri) {
        val file = CoverImages.save(context, picture)
        CoverImages.delete(get(uuid))
        val url = Uri.fromFile(file).toString()
        prefs?.edit()?.putString(uuid, url)?.apply()
        _covers.value = _covers.value + (uuid to url)
    }

    fun clear(uuid: String) {
        CoverImages.delete(get(uuid))
        prefs?.edit()?.remove(uuid)?.apply()
        _covers.value = _covers.value - uuid
    }
}
