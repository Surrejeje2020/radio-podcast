package com.rossradio.app.ui.podcast

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.podcast.PodcastSummary
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PodcastSearchState(
    val query: String = "",
    val results: List<PodcastSummary> = emptyList(),
    val top: List<PodcastSummary> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val refreshing: Boolean = false,
)

/** Podcasts tab (search, top chart, subscriptions) and the podcast parts of Library. */
@OptIn(FlowPreview::class)
class PodcastViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = (app as RossRadioApplication).podcasts

    private val _state = MutableStateFlow(PodcastSearchState())
    val state: StateFlow<PodcastSearchState> = _state.asStateFlow()

    val subscriptions = repo.subscriptions.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val inProgress = repo.inProgress.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val latest = repo.latest.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val played = repo.played.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val downloads = repo.downloaded.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val downloadsBytes = repo.downloads.totalBytes.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    private val queryFlow = MutableStateFlow("")
    private var searchJob: Job? = null

    init {
        viewModelScope.launch { runCatching { repo.downloads.cleanUp() } }
        loadTop()
        refreshSubscriptions(force = false)
        viewModelScope.launch {
            queryFlow.drop(1).debounce(500).distinctUntilChanged().collect { search(it) }
        }
    }

    fun onQueryChange(query: String) {
        _state.value = _state.value.copy(query = query)
        queryFlow.value = query
    }

    fun retry() {
        if (_state.value.query.isBlank()) loadTop() else search(_state.value.query)
    }

    fun refreshSubscriptions(force: Boolean = true) {
        viewModelScope.launch {
            _state.value = _state.value.copy(refreshing = true)
            runCatching { repo.refreshSubscriptions(maxAgeMs = if (force) 0 else 60 * 60 * 1000L) }
            _state.value = _state.value.copy(refreshing = false)
        }
    }

    /** Prepares a podcast page; [onReady] navigates once the header is saved. */
    fun open(summary: PodcastSummary, onReady: () -> Unit) {
        viewModelScope.launch {
            runCatching { repo.ensure(summary) }
            onReady()
        }
    }

    /** Follows or unfollows straight from a search or chart result. */
    fun toggleFollow(summary: PodcastSummary, following: Boolean) {
        viewModelScope.launch {
            if (following) {
                repo.setSubscribed(summary.feedUrl, false)
            } else {
                runCatching { repo.ensure(summary) }
                repo.setSubscribed(summary.feedUrl, true)
                // Loads the episodes so the podcast shows up complete in Home and Library.
                runCatching { repo.refresh(summary.feedUrl, summary) }
            }
        }
    }

    fun download(episodeId: String) {
        viewModelScope.launch { repo.download(episodeId) }
    }

    fun removeDownload(episodeId: String) {
        viewModelScope.launch { repo.downloads.remove(episodeId) }
    }

    fun removeAllDownloads() {
        viewModelScope.launch { repo.downloads.removeAll() }
    }

    fun setCompleted(episodeId: String, completed: Boolean) {
        viewModelScope.launch { repo.setCompleted(episodeId, completed) }
    }

    private fun loadTop() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = _state.value.query.isBlank(), error = null)
            val result = runCatching { repo.top() }
            _state.value = _state.value.copy(
                loading = false,
                top = result.getOrDefault(_state.value.top),
                error = if (result.isFailure && _state.value.query.isBlank()) "Couldn't load podcasts. Check your connection." else null,
            )
        }
    }

    private fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _state.value = _state.value.copy(results = emptyList(), loading = false, error = null)
            return
        }
        searchJob = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            val result = runCatching { repo.search(query.trim()) }
            _state.value = _state.value.copy(
                loading = false,
                results = result.getOrDefault(emptyList()),
                error = result.exceptionOrNull()?.let { "Search failed. Check your connection." },
            )
        }
    }
}
