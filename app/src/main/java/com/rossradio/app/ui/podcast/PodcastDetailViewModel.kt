package com.rossradio.app.ui.podcast

import android.app.Application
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
