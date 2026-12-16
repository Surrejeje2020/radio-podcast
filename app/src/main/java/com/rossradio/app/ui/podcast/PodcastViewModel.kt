package com.rossradio.app.ui.podcast

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.podcast.FeedLinkResolver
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class PodcastSearchState(
    val query: String = "",
    val results: List<PodcastSummary> = emptyList(),
    val top: List<PodcastSummary> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val refreshing: Boolean = false,
    /** Why the Top in Italy chart couldn't be loaded, shown under its title. */
    val topError: String? = null,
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

    private val prefs = app.getSharedPreferences("rossradio", android.content.Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val queryFlow = MutableStateFlow("")

    /** Matches inside the episodes of the podcasts you follow, for the current query. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val episodeMatches: StateFlow<List<com.rossradio.app.data.db.EpisodeWithPodcast>> = queryFlow
        .debounce(300)
        .map { it.trim() }
        .distinctUntilChanged()
        .flatMapLatest { q ->
            if (q.length < 3 || FeedLinkResolver.looksLikeLink(q)) flowOf(emptyList()) else repo.searchEpisodes(q)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var searchJob: Job? = null

    init {
        viewModelScope.launch { runCatching { repo.downloads.cleanUp() } }
        // Last chart that loaded, so the list isn't empty while (or if) the new one fails.
        runCatching {
            prefs.getString(KEY_TOP_CACHE, null)?.let { _state.value = _state.value.copy(top = json.decodeFromString<List<PodcastSummary>>(it)) }
        }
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

    fun retryTop() {
        if (!_state.value.loading) loadTop()
    }

    private fun loadTop() {
        viewModelScope.launch {
            val hasTop = _state.value.top.isNotEmpty()
            _state.value = _state.value.copy(loading = _state.value.query.isBlank() && !hasTop, topError = null)
            val result = runCatching { repo.top() }
            val top = result.getOrNull()?.takeIf { it.isNotEmpty() }
            if (top != null) runCatching { prefs.edit().putString(KEY_TOP_CACHE, json.encodeToString(top)).apply() }
            val problem = when {
                result.isFailure -> describe(result.exceptionOrNull()!!)
                top == null -> "the chart came back empty"
                else -> null
            }
            _state.value = _state.value.copy(
                loading = false,
                top = top ?: _state.value.top,
                topError = problem?.let { "Couldn't update the chart ($it)." },
                error = if (problem != null && _state.value.top.isEmpty() && _state.value.query.isBlank()) {
                    "Couldn't load podcasts ($problem)."
                } else null,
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
            if (FeedLinkResolver.looksLikeLink(query)) {
                val result = runCatching { repo.fromLink(query) }
                _state.value = _state.value.copy(
                    loading = false,
                    results = listOfNotNull(result.getOrNull()),
                    error = result.exceptionOrNull()?.let { "Couldn't open a podcast from this link (${describe(it)})." },
                )
                return@launch
            }
            val result = runCatching { repo.search(query.trim()) }
            _state.value = _state.value.copy(
                loading = false,
                results = result.getOrDefault(emptyList()),
                error = result.exceptionOrNull()?.let { "Search failed (${describe(it)})." },
            )
        }
    }

    private companion object {
        const val KEY_TOP_CACHE = "top_chart_cache"

        /** Short reason for the user, e.g. "HTTP 503" or "no connection". */
        fun describe(e: Throwable): String = when (e) {
            is java.net.UnknownHostException -> "no connection"
            is java.net.SocketTimeoutException -> "timed out"
            else -> (e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "error").take(80)
        }
    }
}
