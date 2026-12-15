package com.rossradio.app.ui.podcast

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.rossradio.app.RossRadioApplication
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PodcastDetailViewModel(app: Application, savedState: SavedStateHandle) : AndroidViewModel(app) {

    private val repo = (app as RossRadioApplication).podcasts
    val feedUrl: String = checkNotNull(savedState["feed"])

    val podcast = repo.podcast(feedUrl).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val episodes = repo.episodes(feedUrl).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = repo.podcastNow(feedUrl)
            // Feeds opened in the last 15 minutes are shown from the database.
            if (saved == null || System.currentTimeMillis() - saved.lastRefreshedAt > 15 * 60 * 1000L) refresh()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            runCatching { repo.refresh(feedUrl) }
                .onFailure { _error.value = "Couldn't load this podcast's episodes." }
            _loading.value = false
        }
    }

    fun toggleSubscribed() {
        val subscribed = podcast.value?.subscribedAt != null
        viewModelScope.launch { repo.setSubscribed(feedUrl, !subscribed) }
    }

    /** Saves a picture from the gallery as this podcast's cover (square, at most 800 px). */
    fun setCover(picture: android.net.Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val saved = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val resolver = app.contentResolver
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
                    val dir = File(app.filesDir, "covers").apply { mkdirs() }
                    val file = File(dir, "cover-${System.currentTimeMillis()}.jpg")
                    file.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    file
                }
            }
            saved.onSuccess { repo.setCustomArtwork(feedUrl, it) }
                .onFailure { _error.value = "Couldn't use that picture." }
        }
    }

    fun restoreCover() {
        viewModelScope.launch { repo.clearCustomArtwork(feedUrl) }
    }

    fun download(episodeId: String) {
        viewModelScope.launch { repo.download(episodeId) }
    }

    fun removeDownload(episodeId: String) {
        viewModelScope.launch { repo.downloads.remove(episodeId) }
    }

    fun setCompleted(episodeId: String, completed: Boolean) {
        viewModelScope.launch { repo.setCompleted(episodeId, completed) }
    }
}
