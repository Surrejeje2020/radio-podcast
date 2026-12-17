package com.rossradio.app.ui.radio

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rossradio.app.RossRadioApplication
import com.rossradio.app.data.radio.Station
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

enum class Region(val label: String, val countryCode: String?) {
    Italy("Italy", "IT"),
    World("Worldwide", null),
}

data class RadioUiState(
    val query: String = "",
    val region: Region = Region.Italy,
    val tag: String? = null,
    val tags: List<String> = DEFAULT_TAGS,
    val stations: List<Station> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

private val DEFAULT_TAGS = listOf("news", "pop", "rock", "dance", "jazz", "classical", "talk", "80s", "90s", "chillout", "sports", "hits")

/** State for the Radio tab (search) and the Library tab (favourites, history). */
@OptIn(FlowPreview::class)
class RadioViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = (app as RossRadioApplication).radio

    private val _state = MutableStateFlow(RadioUiState())
    val state: StateFlow<RadioUiState> = _state.asStateFlow()

    val favorites = repo.favorites.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val recent = repo.recent.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val favoriteIds = repo.favoriteIds.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Most played Italian stations, for the Home tab. */
    private val _topItaly = MutableStateFlow<List<Station>>(emptyList())
    val topItaly: StateFlow<List<Station>> = _topItaly.asStateFlow()

    private val queryFlow = MutableStateFlow("")
    private var searchJob: Job? = null

    init {
        load()
        loadTopItaly()
        viewModelScope.launch {
            val top = runCatching { repo.topTags() }.getOrDefault(emptyList())
            _state.value = _state.value.copy(tags = (DEFAULT_TAGS + top).distinct().take(30))
        }
        viewModelScope.launch {
            queryFlow.drop(1).debounce(450).distinctUntilChanged().collect { load() }
        }
    }

    fun onQueryChange(query: String) {
        _state.value = _state.value.copy(query = query)
        queryFlow.value = query
    }

    fun onRegionChange(region: Region) {
        if (region == _state.value.region) return
        _state.value = _state.value.copy(region = region)
        load()
    }

    fun onTagClick(tag: String) {
        _state.value = _state.value.copy(tag = if (_state.value.tag == tag) null else tag)
        load()
    }

    fun retry() = load()

    fun toggleFavorite(station: Station) {
        viewModelScope.launch {
            repo.toggleFavorite(station)
            com.rossradio.app.widget.SmartWidget.refresh(getApplication())
        }
    }

    fun onPlayed(station: Station) {
        viewModelScope.launch { runCatching { repo.onPlayed(station) } }
    }

    fun clearHistory() {
        viewModelScope.launch { repo.clearHistory() }
    }

    fun loadTopItaly() {
        viewModelScope.launch {
            runCatching { repo.search(name = null, countryCode = "IT", tag = null) }
                .onSuccess { _topItaly.value = it.take(20) }
        }
    }

    private fun load() {
        val s = _state.value
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            val result = runCatching {
                repo.search(name = s.query.takeIf { it.isNotBlank() }, countryCode = s.region.countryCode, tag = s.tag)
            }
            _state.value = _state.value.copy(
                loading = false,
                stations = result.getOrDefault(_state.value.stations),
                error = result.exceptionOrNull()?.let { "Couldn't load stations. Check your connection." },
            )
        }
    }
}
