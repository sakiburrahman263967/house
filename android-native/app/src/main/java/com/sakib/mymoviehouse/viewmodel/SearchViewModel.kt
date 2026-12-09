package com.sakib.mymoviehouse.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.data.repository.SearchSourceState
import com.sakib.mymoviehouse.data.repository.SearchSourceStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DedicatedSearchUiState(
    val query: String = "",
    val typeFilter: String = "all", // all | movie | series (client-side only)
    val isSearching: Boolean = false,
    val isSuggesting: Boolean = false,
    val hasSubmittedSearch: Boolean = false,
    val results: List<Meta> = emptyList(),
    val liveSuggestions: List<Meta> = emptyList(),
    val suggestedTrending: List<Meta> = emptyList(),
    val sourceStatuses: List<SearchSourceStatus> = emptyList(),
    val error: String? = null,
)

class SearchViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow(DedicatedSearchUiState())
    val uiState: StateFlow<DedicatedSearchUiState> = _uiState.asStateFlow()

    val recentSearches: StateFlow<List<String>> = PrefsStore.recentSearches

    private var suggestJob: Job? = null
    private var searchJob: Job? = null
    private val retryJobs = mutableMapOf<String, Job>()

    init {
        loadTrendingSuggestions()
    }

    private fun loadTrendingSuggestions() {
        viewModelScope.launch {
            try {
                val trending = repository.search("action")
                _uiState.value = _uiState.value.copy(suggestedTrending = trending.take(12))
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Leave suggestedTrending empty on initial cold failure
            }
        }
    }

    fun onQueryChanged(query: String) {
        suggestJob?.cancel()
        searchJob?.cancel()
        cancelRetryJobs()

        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                query = query,
                isSearching = false,
                isSuggesting = false,
                hasSubmittedSearch = false,
                results = emptyList(),
                liveSuggestions = emptyList(),
                sourceStatuses = emptyList(),
                error = null,
            )
            return
        }

        if (trimmed.length < 2) {
            _uiState.value = _uiState.value.copy(
                query = query,
                isSearching = false,
                isSuggesting = false,
                hasSubmittedSearch = false,
                results = emptyList(),
                liveSuggestions = emptyList(),
                sourceStatuses = emptyList(),
                error = null,
            )
            return
        }

        _uiState.value = _uiState.value.copy(
            query = query,
            isSuggesting = true,
            hasSubmittedSearch = false,
            error = null,
        )

        suggestJob = viewModelScope.launch {
            delay(250)
            try {
                val suggestions = repository.suggestMedia(trimmed, limit = 8)
                _uiState.value = _uiState.value.copy(
                    liveSuggestions = suggestions.take(8),
                    isSuggesting = false,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(isSuggesting = false)
            }
        }

        searchJob = viewModelScope.launch {
            delay(450)
            executeSearch(trimmed, saveRecent = false)
        }
    }

    fun submitSearch(query: String = _uiState.value.query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = _uiState.value.copy(error = "Enter a title or keyword to search.")
            return
        }
        if (trimmed.length < 2) {
            _uiState.value = _uiState.value.copy(error = "Enter at least 2 characters to search.")
            return
        }

        searchJob?.cancel()
        cancelRetryJobs()
        PrefsStore.addRecentSearch(trimmed)
        _uiState.value = _uiState.value.copy(
            query = trimmed,
            hasSubmittedSearch = true,
            isSearching = true,
            results = emptyList(),
            sourceStatuses = emptyList(),
            error = null,
        )

        if (_uiState.value.liveSuggestions.isEmpty()) {
            suggestJob?.cancel()
            suggestJob = viewModelScope.launch {
                try {
                    val suggestions = repository.suggestMedia(trimmed, limit = 8)
                    _uiState.value = _uiState.value.copy(
                        liveSuggestions = suggestions.take(8),
                        isSuggesting = false,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    _uiState.value = _uiState.value.copy(isSuggesting = false)
                }
            }
        }

        searchJob = viewModelScope.launch {
            executeSearch(trimmed, saveRecent = true)
        }
    }

    private suspend fun executeSearch(trimmed: String, saveRecent: Boolean) {
        val mergeLock = Mutex()
        val mergedMap = linkedMapOf<String, Meta>()
        val statusMap = linkedMapOf<String, SearchSourceStatus>()

        _uiState.value = _uiState.value.copy(
            isSearching = true,
            results = emptyList(),
            sourceStatuses = emptyList(),
            error = null,
        )

        try {
            repository.searchProgressive(
                query = trimmed,
                onSourceStatus = { status ->
                    mergeLock.withLock {
                        statusMap[status.sourceId] = status
                        val snapshotStatuses = statusMap.values.toList()
                        val anyLoading = snapshotStatuses.any { it.state == SearchSourceState.LOADING }
                        val hasResultsNow = mergedMap.isNotEmpty()
                        _uiState.value = _uiState.value.copy(
                            sourceStatuses = snapshotStatuses,
                            isSearching = anyLoading && !hasResultsNow,
                        )
                    }
                },
                onSourceBatch = { _, batch ->
                    mergeLock.withLock {
                        batch.forEach { meta ->
                            mergedMap.putIfAbsent(metaDedupeKey(meta), meta)
                        }
                        val mergedList = mergedMap.values.toList()
                        _uiState.value = _uiState.value.copy(
                            results = mergedList,
                            isSearching = false,
                            error = null,
                        )
                    }
                },
            )

            val (finalResults, finalStatuses) = mergeLock.withLock {
                mergedMap.values.toList() to statusMap.values.toList()
            }
            if (saveRecent || finalResults.isNotEmpty()) {
                PrefsStore.addRecentSearch(trimmed)
            }

            val allFailedOrTimedOut = finalResults.isEmpty() &&
                finalStatuses.isNotEmpty() &&
                finalStatuses.all { it.state == SearchSourceState.TIMED_OUT || it.state == SearchSourceState.ERROR }

            val errMessage = if (allFailedOrTimedOut) {
                "All enabled search sources failed or timed out. Tap Retry on a source above."
            } else {
                null
            }

            _uiState.value = _uiState.value.copy(
                isSearching = false,
                results = finalResults,
                sourceStatuses = finalStatuses,
                error = errMessage,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            _uiState.value = _uiState.value.copy(
                isSearching = false,
                error = ApiErrorParser.format(e, "Search failed"),
            )
        }
    }

    fun retrySource(sourceId: String) {
        val trimmed = _uiState.value.query.trim()
        if (trimmed.length < 2) {
            _uiState.value = _uiState.value.copy(error = "Enter at least 2 characters before retrying a source.")
            return
        }

        retryJobs[sourceId]?.cancel()
        retryJobs[sourceId] = viewModelScope.launch {
            try {
                val items = repository.retrySingleSearchSource(
                    sourceId = sourceId,
                    query = trimmed,
                    onSourceStatus = { status ->
                        val updatedStatuses = upsertStatus(_uiState.value.sourceStatuses, status)
                        _uiState.value = _uiState.value.copy(sourceStatuses = updatedStatuses)
                    },
                )
                if (items.isNotEmpty()) {
                    val merged = (_uiState.value.results + items).distinctBy { metaDedupeKey(it) }
                    _uiState.value = _uiState.value.copy(
                        results = merged,
                        isSearching = false,
                        error = null,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val existingLabel = _uiState.value.sourceStatuses
                    .firstOrNull { it.sourceId == sourceId }?.label ?: sourceId
                val updated = upsertStatus(
                    _uiState.value.sourceStatuses,
                    SearchSourceStatus(
                        sourceId = sourceId,
                        label = existingLabel,
                        state = SearchSourceState.ERROR,
                        count = 0,
                        error = ApiErrorParser.format(e, null),
                    ),
                )
                _uiState.value = _uiState.value.copy(sourceStatuses = updated)
            }
        }
    }

    /** Client-side filter only; never cancels or restarts active searches. */
    fun setTypeFilter(type: String) {
        _uiState.value = _uiState.value.copy(typeFilter = type)
    }

    fun clearQuery() {
        suggestJob?.cancel()
        searchJob?.cancel()
        cancelRetryJobs()
        _uiState.value = _uiState.value.copy(
            query = "",
            results = emptyList(),
            liveSuggestions = emptyList(),
            sourceStatuses = emptyList(),
            isSearching = false,
            isSuggesting = false,
            hasSubmittedSearch = false,
            error = null,
        )
    }

    fun clearRecentSearches() {
        PrefsStore.clearRecentSearches()
    }

    private fun cancelRetryJobs() {
        retryJobs.values.forEach { it.cancel() }
        retryJobs.clear()
    }

    private fun upsertStatus(
        current: List<SearchSourceStatus>,
        next: SearchSourceStatus,
    ): List<SearchSourceStatus> {
        val idx = current.indexOfFirst { it.sourceId == next.sourceId }
        return if (idx >= 0) {
            current.toMutableList().apply { set(idx, next) }
        } else {
            current + next
        }
    }

    private fun metaDedupeKey(meta: Meta): String =
        meta.imdbId?.takeIf { it.isNotBlank() }
            ?: meta.id.ifBlank { "${meta.type}:${meta.displayTitle.lowercase()}" }
}
