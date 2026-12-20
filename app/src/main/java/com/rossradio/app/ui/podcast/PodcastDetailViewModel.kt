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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PodcastDetailViewModel(app: Application, savedState: SavedStateHandle) : AndroidViewModel(app) {

    private val repo = (app as RossRadioApplication).podcasts
    val feedUrl: String = checkNotNull(savedState["feed"])

    val podcast = repo.podcast(feedUrl).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val episodes = repo.episodes(feedUrl)
        // A book reads from chapter 1.
        .map { list -> if (com.rossradio.app.data.podcast.isAudiobook(feedUrl)) list.sortedBy { it.publishedAt } else list }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
            val saved = runCatching { com.rossradio.app.data.covers.CoverImages.save(app, picture) }
            saved.onSuccess { repo.setCustomArtwork(feedUrl, it) }
                .onFailure { _error.value = "Couldn't use that picture." }
        }
    }

    private val settings = (app as RossRadioApplication).settings
    private val _notify = MutableStateFlow(settings.podcastNotify(feedUrl))
    val notify: StateFlow<Boolean> = _notify.asStateFlow()
    private val _deleteDays = MutableStateFlow(settings.podcastDeleteDays(feedUrl))
    /** This podcast's auto-delete days, or null for the general setting. */
    val deleteDays: StateFlow<Int?> = _deleteDays.asStateFlow()
    val generalDeleteDays: Int get() = settings.autoDeleteDays.value

    private val _autoNext = MutableStateFlow(settings.podcastAutoNext(feedUrl))
    val autoNext: StateFlow<Boolean> = _autoNext.asStateFlow()

    fun setAutoNext(enabled: Boolean) {
        settings.setPodcastAutoNext(feedUrl, enabled)
        _autoNext.value = enabled
    }

    fun setNotify(enabled: Boolean) {
        settings.setPodcastNotify(feedUrl, enabled)
        _notify.value = enabled
    }

    fun setDeleteDays(days: Int?) {
        settings.setPodcastDeleteDays(feedUrl, days)
        _deleteDays.value = days
        viewModelScope.launch { runCatching { repo.downloads.cleanUp() } }
    }

    fun markAllPlayed() {
        viewModelScope.launch { repo.setAllCompleted(feedUrl) }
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
