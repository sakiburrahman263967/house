package com.sakib.mymoviehouse.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.repository.HomeRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DedicatedSearchUiState(
    val query: String = "",
    val typeFilter: String = "all", // all | movie | series
    val isSearching: Boolean = false,
    val results: List<Meta> = emptyList(),
    val suggestedTrending: List<Meta> = emptyList(),
    val error: String? = null,
)

class SearchViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow(DedicatedSearchUiState())
    val uiState: StateFlow<DedicatedSearchUiState> = _uiState.asStateFlow()

    val recentSearches: StateFlow<List<String>> = PrefsStore.recentSearches

    private var searchJob: Job? = null

    init {
        loadTrendingSuggestions()
    }

    private fun loadTrendingSuggestions() {
        viewModelScope.launch {
            val trending = runCatching { repository.search("action") }.getOrDefault(emptyList())
            _uiState.value = _uiState.value.copy(suggestedTrending = trending.take(12))
        }
    }

    fun onQueryChanged(query: String) {
        _uiState.value = _uiState.value.copy(query = query, error = null)
        searchJob?.cancel()

        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = _uiState.value.copy(isSearching = false, results = emptyList(), error = null)
            return
        }

        if (trimmed.length < 2) {
            _uiState.value = _uiState.value.copy(isSearching = false)
            return
        }

        _uiState.value = _uiState.value.copy(isSearching = true)
        searchJob = viewModelScope.launch {
            delay(280)
            executeSearch(trimmed)
        }
    }

    fun submitSearch(query: String = _uiState.value.query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        _uiState.value = _uiState.value.copy(query = trimmed, isSearching = true, error = null)
        searchJob = viewModelScope.launch {
            executeSearch(trimmed)
        }
    }

    private suspend fun executeSearch(trimmed: String) {
        try {
            val items = repository.search(trimmed)
            PrefsStore.addRecentSearch(trimmed)
            _uiState.value = _uiState.value.copy(
                isSearching = false,
                results = items,
                error = null,
            )
        } catch (e: Exception) {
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
        _uiState.value = _uiState.value.copy(query = "", results = emptyList(), isSearching = false, error = null)
    }

    fun clearRecentSearches() {
        PrefsStore.clearRecentSearches()
    }
}
