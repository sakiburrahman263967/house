package com.sakib.mymoviehouse.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.repository.HomeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

data class DedicatedSearchUiState(
    val query: String = "",
    val typeFilter: String = "all", // all | movie | series
    val isSearching: Boolean = false,
    val results: List<Meta> = emptyList(),
    val liveSuggestions: List<Meta> = emptyList(),
    val suggestedTrending: List<Meta> = emptyList(),
    val error: String? = null,
)

class SearchViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow(DedicatedSearchUiState())
    val uiState: StateFlow<DedicatedSearchUiState> = _uiState.asStateFlow()

    val recentSearches: StateFlow<List<String>> = PrefsStore.recentSearches

    private var searchJob: Job? = null
    private var localSuggestJob: Job? = null
    private val searchRequestId = AtomicInteger(0)

    init {
        loadTrendingSuggestions()
    }

    private fun loadTrendingSuggestions() {
        viewModelScope.launch {
            try {
                val trending = repository.search("action")
                _uiState.value = _uiState.value.copy(suggestedTrending = trending.take(8))
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {}
        }
    }

    fun onQueryChanged(query: String) {
        _uiState.value = _uiState.value.copy(query = query, error = null)
        searchJob?.cancel()
        localSuggestJob?.cancel()

        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                isSearching = false,
                results = emptyList(),
                liveSuggestions = emptyList(),
                error = null,
            )
            return
        }

        // Immediate local/trending title suggestions while typing
        val trendingMatches = _uiState.value.suggestedTrending
            .filter { it.displayTitle.contains(trimmed, ignoreCase = true) }
        _uiState.value = _uiState.value.copy(liveSuggestions = trendingMatches.take(5))
        localSuggestJob = viewModelScope.launch {
            try {
                val cachedMatches = repository.getLocalSearchCandidates(trimmed)
                if (_uiState.value.query.trim() == trimmed) {
                    val combined = (cachedMatches + _uiState.value.liveSuggestions)
                        .distinctBy { it.imdbId ?: it.id.ifBlank { "${it.type}:${it.displayTitle}" } }
                        .take(5)
                    _uiState.value = _uiState.value.copy(liveSuggestions = combined)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {}
        }

        if (trimmed.length < 2) {
            _uiState.value = _uiState.value.copy(isSearching = false)
            return
        }

        val reqId = searchRequestId.incrementAndGet()
        _uiState.value = _uiState.value.copy(isSearching = true)
        searchJob = viewModelScope.launch {
            delay(250) // 250ms debounce
            executeSearch(trimmed, reqId)
        }
    }

    fun submitSearch(query: String = _uiState.value.query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        val reqId = searchRequestId.incrementAndGet()
        _uiState.value = _uiState.value.copy(query = trimmed, isSearching = true, error = null)
        searchJob = viewModelScope.launch {
            executeSearch(trimmed, reqId)
        }
    }

    private suspend fun executeSearch(trimmed: String, reqId: Int) {
        try {
            val items = repository.search(trimmed)
            if (reqId != searchRequestId.get()) return
            PrefsStore.addRecentSearch(trimmed)
            _uiState.value = _uiState.value.copy(
                isSearching = false,
                results = items,
                liveSuggestions = items.take(5),
                error = null,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (reqId != searchRequestId.get()) return
            _uiState.value = _uiState.value.copy(
                isSearching = false,
                error = ApiErrorParser.format(e, "Search failed"),
            )
        }
    }

    fun setTypeFilter(type: String) {
        _uiState.value = _uiState.value.copy(typeFilter = type)
    }

    fun clearQuery() {
        searchJob?.cancel()
        localSuggestJob?.cancel()
        searchRequestId.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            query = "",
            results = emptyList(),
            liveSuggestions = emptyList(),
            isSearching = false,
            error = null,
        )
    }

    fun clearRecentSearches() {
        PrefsStore.clearRecentSearches()
    }
}
