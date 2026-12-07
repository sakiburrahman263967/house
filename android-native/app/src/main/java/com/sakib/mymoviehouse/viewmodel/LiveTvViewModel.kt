package com.sakib.mymoviehouse.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.remote.DefaultIptvPlaylists
import com.sakib.mymoviehouse.data.repository.HomeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LiveTvUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val allChannels: List<IptvChannel> = emptyList(),
    val playlists: List<IptvPlaylist> = emptyList(),
    val adultConfirmed: Boolean = PrefsStore.isAdultConfirmed(),
    val categories: List<String> = emptyList(),
    val categoryCounts: Map<String, Int> = emptyMap(),
    val playlistNames: List<String> = emptyList(),
    val playlistCounts: Map<String, Int> = emptyMap(),
    val selectedCategory: String = "All",
    val selectedPlaylist: String = "All",
    val searchQuery: String = "",
    val playlistCount: Int = 0,
    val retryingPlaylistId: String? = null,
    val error: String? = null,
) {
    val hasHiddenAdultPlaylist: Boolean
        get() = playlists.any { it.enabled && it.adult }

    val failedPlaylists: List<IptvPlaylist>
        get() = playlists.filter { it.enabled && !it.lastError.isNullOrBlank() }

    val filteredChannels: List<IptvChannel>
        get() = DefaultIptvPlaylists.filterChannelsForSelection(
            channels = allChannels,
            playlists = playlists,
            adultConfirmed = adultConfirmed,
            selectedCategory = selectedCategory,
            selectedPlaylist = selectedPlaylist,
            searchQuery = searchQuery,
            categoryDetector = ::detectLiveCategory,
        )
}

fun detectLiveCategory(ch: IptvChannel): String {
    val pre = ch.category?.takeIf { it.isNotBlank() } ?: ch.group?.takeIf { it.isNotBlank() }
    val text = "${ch.name} ${ch.rawGroup.orEmpty()} ${ch.group.orEmpty()} ${ch.logo.orEmpty()}".lowercase()
    return when {
        ch.adult -> "Adult"
        Regex("\\b(xxx|adult|18\\+|porn|playboy|hustler|brazzers|penthouse|redlight|erotic|babes|dorcel|nsfw)\\b").containsMatchIn(text) -> "Adult"
        Regex("\\b(sport|sports|t sports|sony ten|star sports|bein|espn|cricket|football|soccer|wwe|ufc|willow|supersport|sky sport|eurosport|dazn|ptv sports)\\b").containsMatchIn(text) -> "Sports"
        Regex("\\b(movie|movies|cinema|film|films|hbo|star movies|zee cinema|sony max|cinemax|cine|goldmines|star gold|b4u movie)\\b").containsMatchIn(text) -> "Movies"
        Regex("\\b(series|tv series|serial|season|episode|drama series|web series)\\b").containsMatchIn(text) -> "TV Series"
        Regex("\\b(music|mtv|vh1|9xm|9x jalwa|8xm|sangeet|b4u music|mastiii|songs|radio)\\b").containsMatchIn(text) -> "Music"
        Regex("\\b(news|samachar|khobor|somoy|jamuna|ekattor|dbc|channel 24|cnn|bbc|al jazeera|ndtv|aaj tak|republic|abp|india today|bloomberg|euronews)\\b").containsMatchIn(text) -> "News"
        Regex("\\b(cartoon|kids|pogo|nickelodeon|nick|disney|sonic|hungama|toon|anime|animation|duronto|chuchu)\\b").containsMatchIn(text) -> "Kids"
        Regex("\\b(documentary|discovery|national geographic|nat geo|natgeo|animal planet|history|bbc earth|tlc|smithsonian)\\b").containsMatchIn(text) -> "Documentary"
        !pre.isNullOrBlank() -> pre
        else -> "Entertainment"
    }
}

class LiveTvViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow(LiveTvUiState())
    val uiState: StateFlow<LiveTvUiState> = _uiState.asStateFlow()
    private val batchMutex = Mutex()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            val confirmed = PrefsStore.isAdultConfirmed()
            val initialPlaylists = repository.fetchIptvPlaylists()
            _uiState.value = _uiState.value.copy(
                isLoading = _uiState.value.allChannels.isEmpty(),
                playlists = initialPlaylists,
                playlistCount = initialPlaylists.count { it.enabled },
                adultConfirmed = confirmed,
                error = null,
            )
            try {
                val staged = mutableListOf<IptvChannel>()
                val res = withContext(Dispatchers.IO) {
                    repository.fetchIptvChannels(
                        onBatch = { batch ->
                            viewModelScope.launch {
                                batchMutex.withLock {
                                    val existingIds = staged.map { it.id }.toHashSet()
                                    val fresh = batch.filter { existingIds.add(it.id) }
                                    if (fresh.isNotEmpty()) {
                                        staged.addAll(fresh)
                                        val curPlaylists = repository.fetchIptvPlaylists()
                                        val snapshot = buildUiProjection(
                                            channels = staged.toList(),
                                            playlists = curPlaylists,
                                            adultConfirmed = PrefsStore.isAdultConfirmed(),
                                            selectedCategory = _uiState.value.selectedCategory,
                                        )
                                        _uiState.value = _uiState.value.copy(
                                            isLoading = false,
                                            allChannels = staged.toList(),
                                            playlists = curPlaylists,
                                            adultConfirmed = PrefsStore.isAdultConfirmed(),
                                            categories = snapshot.categories,
                                            categoryCounts = snapshot.categoryCounts,
                                            playlistNames = snapshot.playlistNames,
                                            playlistCounts = snapshot.playlistCounts,
                                            playlistCount = curPlaylists.count { it.enabled },
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
                val finalPlaylists = res.playlistStatuses.ifEmpty { repository.fetchIptvPlaylists() }
                val projection = buildUiProjection(
                    channels = res.channels,
                    playlists = finalPlaylists,
                    adultConfirmed = confirmed,
                    selectedCategory = _uiState.value.selectedCategory,
                )
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    allChannels = res.channels,
                    playlists = finalPlaylists,
                    adultConfirmed = confirmed,
                    categories = projection.categories,
                    categoryCounts = projection.categoryCounts,
                    playlistNames = projection.playlistNames,
                    playlistCounts = projection.playlistCounts,
                    playlistCount = finalPlaylists.count { it.enabled },
                    error = null,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = if (_uiState.value.allChannels.isEmpty()) {
                        ApiErrorParser.format(e, "Failed to load Live TV channels")
                    } else null,
                )
            }
        }
    }

    fun refreshChannels() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRefreshing = true, error = null)
            try {
                withContext(Dispatchers.IO) {
                    repository.refreshIptvChannels()
                }
                load()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    error = ApiErrorParser.format(e, "IPTV refresh failed")
                )
            } finally {
                _uiState.value = _uiState.value.copy(isRefreshing = false)
            }
        }
    }

    fun retryPlaylist(playlistId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(retryingPlaylistId = playlistId)
            try {
                withContext(Dispatchers.IO) {
                    repository.retryIptvPlaylist(playlistId)
                }
                load()
            } finally {
                _uiState.value = _uiState.value.copy(retryingPlaylistId = null)
            }
        }
    }

    fun confirmAdultAgeGate() {
        PrefsStore.setAdultConfirmed(true)
        val cur = _uiState.value
        val projection = buildUiProjection(
            channels = cur.allChannels,
            playlists = cur.playlists,
            adultConfirmed = true,
            selectedCategory = "Adult 18+",
        )
        _uiState.value = cur.copy(
            adultConfirmed = true,
            selectedCategory = "Adult 18+",
            categories = projection.categories,
            categoryCounts = projection.categoryCounts,
            playlistNames = projection.playlistNames,
            playlistCounts = projection.playlistCounts,
        )
    }

    fun selectCategory(cat: String) {
        val cur = _uiState.value
        val projection = buildUiProjection(
            channels = cur.allChannels,
            playlists = cur.playlists,
            adultConfirmed = cur.adultConfirmed,
            selectedCategory = cat,
        )
        _uiState.value = cur.copy(
            selectedCategory = cat,
            playlistNames = projection.playlistNames,
            playlistCounts = projection.playlistCounts,
        )
    }

    fun selectPlaylist(playlist: String) {
        _uiState.value = _uiState.value.copy(selectedPlaylist = playlist)
    }

    fun onSearchChanged(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
    }

    private data class LiveUiProjection(
        val categories: List<String>,
        val categoryCounts: Map<String, Int>,
        val playlistNames: List<String>,
        val playlistCounts: Map<String, Int>,
    )

    private fun buildUiProjection(
        channels: List<IptvChannel>,
        playlists: List<IptvPlaylist>,
        adultConfirmed: Boolean,
        selectedCategory: String,
    ): LiveUiProjection {
        val catCounts = DefaultIptvPlaylists.computeVisibleCategoryCounts(
            channels = channels,
            playlists = playlists,
            adultConfirmed = adultConfirmed,
            categoryDetector = ::detectLiveCategory,
        )
        val categories = catCounts.keys.toList().ifEmpty { listOf("All") }
        val plCounts = DefaultIptvPlaylists.computeVisiblePlaylistCounts(
            channels = channels,
            playlists = playlists,
            adultConfirmed = adultConfirmed,
            selectedCategory = selectedCategory,
        )
        val plNames = plCounts.keys.toList()
        return LiveUiProjection(
            categories = categories,
            categoryCounts = catCounts,
            playlistNames = plNames,
            playlistCounts = plCounts,
        )
    }
}

