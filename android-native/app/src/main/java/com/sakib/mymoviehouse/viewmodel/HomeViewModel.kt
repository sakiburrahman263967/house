package com.sakib.mymoviehouse.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.CacheKind
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PRESET_STREAMING_PLATFORMS
import com.sakib.mymoviehouse.data.model.PlatformPreset
import com.sakib.mymoviehouse.data.model.WatchProgress
import com.sakib.mymoviehouse.data.remote.AdultPlatformCatalogHelper
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.remote.TmdbClient
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.startup.AppStartupCoordinator
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class HomeCategoryFilter(val key: String, val label: String) {
    ALL("all", "All Content"),
    MOVIES("movies", "Movies"),
    SERIES("series", "TV Series"),
    ADULT("adult", "Adult (18+)"),
    CLOUDSTREAM("cloudstream", "CloudStream & BDIX"),
}

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Success(
        val rows: List<Catalog>,
        val featured: List<Meta>,
        val movies: List<Meta>,
        val totalCatalogCount: Int,
        val totalAdultCatalogCount: Int = 0,
        val liveTvChannelCount: Int,
        val isUpdatingRows: Boolean = false,
    ) : HomeUiState
    data class Error(val message: String) : HomeUiState
}

data class PlatformShelfState(
    val category: String = "all",
    val selectedPlatform: PlatformPreset = PRESET_STREAMING_PLATFORMS.first(),
    val hasUserSelectedPlatform: Boolean = false,
    val categoryDefs: List<TmdbClient.PlatformCategoryDef> = emptyList(),
    val categoryRows: Map<String, Catalog> = emptyMap(),
    val loadingCategoryIds: Set<String> = emptySet(),
    val categoryErrors: Map<String, String> = emptyMap(),
    val infoMessage: String? = null,
    val items: List<Meta> = emptyList(),
    val isLoading: Boolean = false,
    val showModal: Boolean = false,
    val modalTab: String = "all", // all | movie | series | documentary
    val modalSearch: String = "",
    val showAddModal: Boolean = false,
) {
    val modalFilteredItems: List<Meta>
        get() {
            val q = modalSearch.trim().lowercase()
            return items.filter { m ->
                val tabOk = when (modalTab) {
                    "movie" -> m.type == "movie" && m.isDocumentary != true
                    "series" -> m.type == "series" || m.type == "tv"
                    "documentary" -> m.isDocumentary == true || m.safeGenres.any { it.contains("doc", true) }
                    else -> true
                }
                val searchOk = q.isEmpty() || m.displayTitle.lowercase().contains(q)
                tabOk && searchOk
            }
        }
}

data class CatalogExplorerState(
    val catalog: Catalog? = null,
    val items: List<Meta> = emptyList(),
    val isLoading: Boolean = false,
    val page: Int = 1,
    val searchQuery: String = "",
    // Film1K filters
    val film1kCountry: String = "all",
    val film1kYear: String = "all",
    val film1kClassic: String = "all",
    val film1kCategory: String = "all",
    // AzNude filters
    val azSection: String = "recent",
    val azLetter: String = "",
)

class HomeViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _categoryFilter = MutableStateFlow(HomeCategoryFilter.ALL)
    val categoryFilter: StateFlow<HomeCategoryFilter> = _categoryFilter.asStateFlow()

    private val _showAllAdultCatalogs = MutableStateFlow(false)
    val showAllAdultCatalogs: StateFlow<Boolean> = _showAllAdultCatalogs.asStateFlow()

    val adultConfirmed: StateFlow<Boolean> = PrefsStore.adultConfirmed

    private val _showAdultAgePrompt = MutableStateFlow(false)
    val showAdultAgePrompt: StateFlow<Boolean> = _showAdultAgePrompt.asStateFlow()

    private val _platformState = MutableStateFlow(PlatformShelfState())
    val platformState: StateFlow<PlatformShelfState> = _platformState.asStateFlow()

    private val _explorerState = MutableStateFlow(CatalogExplorerState())
    val explorerState: StateFlow<CatalogExplorerState> = _explorerState.asStateFlow()

    private val _repoGroupModal = MutableStateFlow<Pair<String, List<Catalog>>?>(null)
    val repoGroupModal: StateFlow<Pair<String, List<Catalog>>?> = _repoGroupModal.asStateFlow()

    val allPlatforms: StateFlow<List<PlatformPreset>> = combine(
        PrefsStore.customPlatforms,
        _platformState,
    ) { custom, _ ->
        custom + PRESET_STREAMING_PLATFORMS
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = PrefsStore.getCustomPlatforms() + PRESET_STREAMING_PLATFORMS,
    )

    val continueWatching: StateFlow<List<WatchProgress>> = PrefsStore.continueWatching
    val watchlist: StateFlow<List<Meta>> = PrefsStore.watchlist

    private var cachedHomeRows: List<Catalog> = emptyList()
    private var allCatalogDefs: List<Catalog> = emptyList()
    private var cloudStreamDefs: List<Catalog> = emptyList()
    private var liveTvCount: Int = 0
    private var loadJob: Job? = null
    private var filterJob: Job? = null
    private var platformJob: Job? = null
    private var explorerJob: Job? = null
    private var prewarmJob: Job? = null
    private var pendingAdultPlatform: PlatformPreset? = null
    private var pendingAdultFilter: Boolean = false
    private val prewarmedMetaKeys = ConcurrentHashMap.newKeySet<String>()

    init {
        load()
        viewModelScope.launch {
            combine(
                LocalSourcesStore.addonsFlow,
                LocalSourcesStore.sourcesVersionFlow,
            ) { addons, version -> addons to version }
                .drop(1)
                .distinctUntilChanged()
                .collectLatest { (addons, version) ->
                    delay(60)
                    AppLogger.addon("HomeViewModel observed source change -> addons=${addons.size}, enabled=${addons.count { it.enabled }}, version=$version")
                    invalidateCachesAndReload()
                }
        }
        viewModelScope.launch {
            PrefsStore.homeSectionsFlow
                .drop(1)
                .distinctUntilChanged()
                .collectLatest { keys ->
                    AppLogger.addon("HomeViewModel observed homeSections change -> count=${keys.size}")
                    if (loadJob?.isActive != true) {
                        applyCategoryFilter(_categoryFilter.value)
                    }
                }
        }
    }

    fun invalidateCachesAndReload() {
        cachedHomeRows = emptyList()
        allCatalogDefs = emptyList()
        cloudStreamDefs = emptyList()
        load(keepExistingRows = _uiState.value is HomeUiState.Success, forceRefresh = false)
    }

    fun load(keepExistingRows: Boolean = false, forceRefresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            AppStartupCoordinator.awaitCoreStorageReady()
            val cachedSnapshot = if (!forceRefresh) {
                withContext(Dispatchers.IO) { repository.getCachedHomeSnapshot(allowStale = true) }
            } else {
                null
            }

            if (cachedSnapshot != null) {
                cachedHomeRows = cachedSnapshot.value.homeRows
                allCatalogDefs = cachedSnapshot.value.catalogDefs.filterNot { it.isSearchRequired }
                liveTvCount = cachedSnapshot.value.iptvCount
                AppLogger.cache("HomeViewModel snapshot hit stale=${cachedSnapshot.isStale} rows=${cachedHomeRows.size} defs=${allCatalogDefs.size}")
                applyCategoryFilter(_categoryFilter.value, isUpdatingRows = cachedSnapshot.isStale)
                AppStartupCoordinator.markHomeDataReady(
                    fromCache = true,
                    rowCount = cachedHomeRows.size + allCatalogDefs.size,
                )
                if (!cachedSnapshot.isStale && cachedHomeRows.isNotEmpty()) {
                    AppStartupCoordinator.awaitFirstHomeFrame()
                    prewarmHomeMeta(cachedHomeRows)
                    return@launch
                }
            } else {
                val current = _uiState.value
                if (keepExistingRows && current is HomeUiState.Success) {
                    _uiState.value = current.copy(isUpdatingRows = true)
                } else {
                    _uiState.value = HomeUiState.Loading
                }
                AppStartupCoordinator.markHomeDataReady(fromCache = true, rowCount = 0)
            }

            // Ensure no network/addon refresh runs before the first Home frame renders
            AppStartupCoordinator.awaitFirstHomeFrame()
            if (cachedHomeRows.isNotEmpty()) {
                prewarmHomeMeta(cachedHomeRows)
            }

            if (forceRefresh) {
                withContext(Dispatchers.IO) {
                    HttpCacheRepository.invalidateKind(CacheKind.CATALOG)
                    PersistentApiCache.invalidateNamespace("home_snapshot")
                    PersistentApiCache.invalidateNamespace("cs_catalog")
                    PersistentApiCache.invalidateNamespace("tmdb_catalog")
                    PersistentApiCache.invalidateNamespace("tmdb_platform")
                }
                if (_platformState.value.hasUserSelectedPlatform) {
                    val selected = _platformState.value.selectedPlatform
                    val isAdultSelected = AdultPlatformCatalogHelper.isAdultPlatformRequest(
                        platformName = selected.name,
                        category = selected.category,
                        platformId = selected.id,
                    )
                    if (!isAdultSelected || PrefsStore.isAdultConfirmed()) {
                        loadPlatformContent(selected, forceRefresh = true)
                    }
                }
            }

            val networkForce = forceRefresh || (cachedSnapshot?.isStale == true)
            try {
                cloudStreamDefs = emptyList()
                val (homeRows, catalogDefs, iptvCount) = coroutineScope {
                    val homeDeferred = async { repository.fetchCatalogRows(forceRefresh = networkForce) }
                    val defsDeferred = async {
                        runCatching { repository.fetchAllCatalogDefinitions(forceRefresh = networkForce) }.getOrDefault(emptyList())
                    }
                    val iptvDeferred = async {
                        runCatching { repository.fetchIptvChannels().total }.getOrDefault(0)
                    }
                    Triple(homeDeferred.await(), defsDeferred.await(), iptvDeferred.await())
                }
                val filteredDefs = catalogDefs.filterNot { it.isSearchRequired }
                if (homeRows.isNotEmpty() || filteredDefs.isNotEmpty() || cachedHomeRows.isEmpty()) {
                    cachedHomeRows = homeRows
                    allCatalogDefs = filteredDefs
                    liveTvCount = iptvCount
                    withContext(Dispatchers.IO) {
                        repository.saveHomeSnapshot(homeRows, filteredDefs, iptvCount)
                    }
                    AppLogger.addon("HomeViewModel rows reloaded -> homeRows=${cachedHomeRows.size}, defs=${allCatalogDefs.size}")
                    applyCategoryFilter(_categoryFilter.value, isUpdatingRows = false)
                    AppStartupCoordinator.markHomeDataReady(
                        fromCache = false,
                        rowCount = cachedHomeRows.size + allCatalogDefs.size,
                    )
                    prewarmHomeMeta(cachedHomeRows)
                } else {
                    val current = _uiState.value
                    if (current is HomeUiState.Success) {
                        _uiState.value = current.copy(isUpdatingRows = false)
                    } else {
                        applyCategoryFilter(_categoryFilter.value, isUpdatingRows = false)
                    }
                    AppStartupCoordinator.markHomeDataReady(fromCache = false, rowCount = cachedHomeRows.size)
                }
            } catch (e: Exception) {
                AppStartupCoordinator.markHomeDataReady(fromCache = false, rowCount = cachedHomeRows.size)
                if (cachedHomeRows.isNotEmpty() || _uiState.value is HomeUiState.Success) {
                    val current = _uiState.value
                    if (current is HomeUiState.Success) {
                        _uiState.value = current.copy(isUpdatingRows = false)
                    }
                } else {
                    _uiState.value = HomeUiState.Error(
                        ApiErrorParser.format(e, "Failed to load Home catalogs")
                    )
                }
            }
        }
    }

    /**
     * Background low-priority prefetch of Meta for Continue Watching + first ~10 visible row items
     * (max 3 concurrent requests, skipped on metered networks when Wi-Fi-only prefetch is ON).
     */
    private fun prewarmHomeMeta(rows: List<Catalog>) {
        if (!NetworkUtils.isPrefetchAllowed()) return
        prewarmJob?.cancel()
        prewarmJob = viewModelScope.launch(Dispatchers.IO) {
            val cwTargets = continueWatching.value.take(6).map { wp ->
                wp.type.ifBlank { "movie" } to wp.id.substringBefore(":")
            }
            val rowTargets = rows.filterNot { isAdultCatalog(it) }
                .flatMap { it.safeItems.take(4) }
                .map { m -> m.type.ifBlank { "movie" } to m.id.substringBefore(":") }
                .distinctBy { "${it.first}:${it.second}" }
                .take(10)

            val combined = (cwTargets + rowTargets)
                .filter { (_, id) -> id.isNotBlank() }
                .distinctBy { "${it.first}:${it.second}" }
                .filter { (t, id) -> prewarmedMetaKeys.add("$t|$id") }

            if (combined.isEmpty()) return@launch
            val semaphore = Semaphore(3)
            coroutineScope {
                combined.map { (targetType, targetId) ->
                    async {
                        semaphore.withPermit {
                            if (!NetworkUtils.isPrefetchAllowed()) return@withPermit
                            runCatching { repository.prefetchMeta(targetType, targetId) }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    fun selectCategory(filter: HomeCategoryFilter) {
        if (filter == HomeCategoryFilter.ADULT && !PrefsStore.isAdultConfirmed()) {
            pendingAdultFilter = true
            _showAdultAgePrompt.value = true
            return
        }
        if (_categoryFilter.value == filter && _uiState.value is HomeUiState.Success) return
        _categoryFilter.value = filter
        if (cachedHomeRows.isEmpty() && allCatalogDefs.isEmpty() && filter != HomeCategoryFilter.CLOUDSTREAM) {
            load()
            return
        }
        applyCategoryFilter(filter)
    }

    fun toggleShowAllAdultCatalogs() {
        _showAllAdultCatalogs.value = !_showAllAdultCatalogs.value
        if (_categoryFilter.value == HomeCategoryFilter.ADULT) {
            applyCategoryFilter(HomeCategoryFilter.ADULT)
        }
    }

    private fun applyCategoryFilter(filter: HomeCategoryFilter, isUpdatingRows: Boolean = false) {
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            val baseAdultDefs = allCatalogDefs.filter { isAdultCatalog(it) }
            val extraAdultCloudDefs = if (filter == HomeCategoryFilter.ADULT && baseAdultDefs.isEmpty()) {
                runCatching { repository.fetchCloudStreamCatalogDefinitions() }
                    .getOrDefault(emptyList())
                    .filter { isAdultCatalog(it) }
            } else {
                emptyList()
            }
            val allAdultDefs = (baseAdultDefs + extraAdultCloudDefs).distinctBy { it.catalogKey }
            val homeMap = cachedHomeRows.associateBy { it.catalogKey }

            val selectedRows: List<Catalog> = when (filter) {
                HomeCategoryFilter.ALL -> {
                    val savedKeys = PrefsStore.getEnabledHomeSections()
                    if (savedKeys.isEmpty()) {
                        val defaultRows = cachedHomeRows.filterNot { isAdultCatalog(it) }
                        if (defaultRows.isNotEmpty()) {
                            defaultRows
                        } else {
                            val fallbackDefs = allCatalogDefs
                                .filterNot { isAdultCatalog(it) }
                                .filter {
                                    it.type.equals("movie", ignoreCase = true) ||
                                        it.type.equals("series", ignoreCase = true) ||
                                        it.type.equals("tv", ignoreCase = true)
                                }
                                .take(6)
                            if (fallbackDefs.isNotEmpty()) hydrateCatalogDefs(fallbackDefs, homeMap)
                            else emptyList()
                        }
                    } else {
                        val defMap = allCatalogDefs.associateBy { it.catalogKey }
                        val targetDefs = savedKeys.mapNotNull { defMap[it] }
                            .filterNot { isAdultCatalog(it) }
                        if (targetDefs.isNotEmpty()) hydrateCatalogDefs(targetDefs, homeMap)
                        else cachedHomeRows.filter { it.catalogKey in savedKeys && !isAdultCatalog(it) }
                    }
                }
                HomeCategoryFilter.MOVIES -> {
                    val defs = allCatalogDefs.filter {
                        it.type.equals("movie", ignoreCase = true) && !isAdultCatalog(it)
                    }.take(14)
                    if (defs.isNotEmpty()) hydrateCatalogDefs(defs, homeMap)
                    else cachedHomeRows.filter { it.type.equals("movie", ignoreCase = true) && !isAdultCatalog(it) }
                }
                HomeCategoryFilter.SERIES -> {
                    val defs = allCatalogDefs.filter {
                        (it.type.equals("series", ignoreCase = true) || it.type.equals("tv", ignoreCase = true)) && !isAdultCatalog(it)
                    }.take(14)
                    if (defs.isNotEmpty()) hydrateCatalogDefs(defs, homeMap)
                    else cachedHomeRows.filter {
                        (it.type.equals("series", ignoreCase = true) || it.type.equals("tv", ignoreCase = true)) && !isAdultCatalog(it)
                    }
                }
                HomeCategoryFilter.ADULT -> {
                    val sortedAdult = sortFilm1kAzNudePinnedFirst(allAdultDefs)
                    val targetDefs = if (_showAllAdultCatalogs.value) {
                        sortedAdult
                    } else {
                        // Hydrate up to 24 prioritized adult definitions (Film1K/AzNude/Ullu/ALTT/etc.)
                        // so empty/blocked scrapers do not crowd out working adult platforms.
                        sortedAdult.take(24)
                    }
                    if (targetDefs.isNotEmpty()) {
                        val hydrated = hydrateCatalogDefs(targetDefs, homeMap)
                        if (_showAllAdultCatalogs.value) hydrated else hydrated.take(12)
                    } else {
                        sortFilm1kAzNudePinnedFirst(cachedHomeRows.filter { isAdultCatalog(it) })
                    }
                }
                HomeCategoryFilter.CLOUDSTREAM -> {
                    if (cloudStreamDefs.isEmpty()) {
                        cloudStreamDefs = runCatching { repository.fetchCloudStreamCatalogDefinitions() }
                            .getOrDefault(emptyList())
                    }
                    val defs = cloudStreamDefs.filterNot { isAdultCatalog(it) }.take(16)
                    if (defs.isNotEmpty()) hydrateCatalogDefs(defs, homeMap)
                    else emptyList()
                }
            }

            val allItems = (selectedRows.ifEmpty { cachedHomeRows })
                .flatMap { it.safeItems }
                .distinctBy { it.id.ifBlank { it.displayTitle } }
            val nonAdultRows = (selectedRows.ifEmpty { cachedHomeRows })
                .filterNot { isAdultCatalog(it) }
            val trendingHeroItems = nonAdultRows
                .filter { row ->
                    val hay = "${row.id} ${row.name}".lowercase()
                    hay.contains("trending") || hay.contains("top") || hay.contains("popular") || hay.contains("featured")
                }
                .flatMap { it.safeItems }
            val heroPool = (trendingHeroItems + nonAdultRows.flatMap { it.safeItems })
                .ifEmpty { _platformState.value.items }
            val featured = heroPool
                .filter { !it.bestBackdrop.isNullOrBlank() }
                .distinctBy { it.id.ifBlank { it.displayTitle } }
                .take(8)

            _uiState.value = HomeUiState.Success(
                rows = selectedRows,
                featured = featured,
                movies = allItems,
                totalCatalogCount = allCatalogDefs.size.coerceAtLeast(cachedHomeRows.size),
                totalAdultCatalogCount = allAdultDefs.size,
                liveTvChannelCount = liveTvCount,
                isUpdatingRows = isUpdatingRows,
            )
        }
    }

    internal fun sortFilm1kAzNudePinnedFirst(defs: List<Catalog>): List<Catalog> =
        AdultPlatformCatalogHelper.sortAdultCatalogsFilm1kAzNudePinnedFirst(defs)

    internal fun curateTop12Adult(defs: List<Catalog>): List<Catalog> =
        AdultPlatformCatalogHelper.curateTop12AdultCatalogs(defs)

    private suspend fun hydrateCatalogDefs(
        defs: List<Catalog>,
        homeMap: Map<String, Catalog>,
    ): List<Catalog> = coroutineScope {
        defs.map { def ->
            async {
                val cached = homeMap[def.catalogKey]
                if (cached != null && cached.safeItems.isNotEmpty()) {
                    cached
                } else {
                    val addonId = def.addonId.orEmpty()
                    val items = if (addonId.isNotBlank()) {
                        runCatching { repository.fetchCatalogItems(addonId, def.type, def.id) }
                            .getOrDefault(emptyList())
                    } else emptyList()
                    def.copy(items = items)
                }
            }
        }.awaitAll().filter { it.safeItems.isNotEmpty() }
    }

    // ─── Streaming Platforms Shelf & Modal ───
    fun selectPlatformCategory(category: String) {
        val combined = allPlatforms.value
        val filtered = if (category == "all") combined else combined.filter { it.category == category }
        val first = filtered.firstOrNull() ?: combined.first()
        if (category.equals("adult", ignoreCase = true)) {
            if (!PrefsStore.isAdultConfirmed()) {
                pendingAdultPlatform = first
                _showAdultAgePrompt.value = true
                _platformState.value = _platformState.value.copy(
                    category = category,
                    selectedPlatform = first,
                    hasUserSelectedPlatform = true,
                    categoryDefs = emptyList(),
                    categoryRows = emptyMap(),
                    loadingCategoryIds = emptySet(),
                    categoryErrors = emptyMap(),
                    items = emptyList(),
                    isLoading = false,
                    infoMessage = "Confirm 18+ age verification to load Adult (18+) platforms (${first.name}, ALTT, etc.).",
                )
                return
            }
            _platformState.value = _platformState.value.copy(
                category = category,
                selectedPlatform = first,
                hasUserSelectedPlatform = true,
                infoMessage = null,
            )
            loadPlatformContent(first)
            return
        }
        _platformState.value = _platformState.value.copy(category = category, selectedPlatform = first)
        if (_platformState.value.hasUserSelectedPlatform) {
            loadPlatformContent(first)
        }
    }

    fun selectPlatform(platform: PlatformPreset) {
        if (AdultPlatformCatalogHelper.isAdultPlatformRequest(
                platformName = platform.name,
                category = platform.category,
                platformId = platform.id,
            ) && !PrefsStore.isAdultConfirmed()
        ) {
            pendingAdultPlatform = platform
            _showAdultAgePrompt.value = true
            _platformState.value = _platformState.value.copy(
                selectedPlatform = platform,
                hasUserSelectedPlatform = true,
                categoryDefs = emptyList(),
                categoryRows = emptyMap(),
                loadingCategoryIds = emptySet(),
                categoryErrors = emptyMap(),
                items = emptyList(),
                isLoading = false,
                infoMessage = "Confirm 18+ age verification to load ${platform.name} categories.",
            )
            return
        }
        _platformState.value = _platformState.value.copy(
            selectedPlatform = platform,
            hasUserSelectedPlatform = true,
            infoMessage = null,
        )
        loadPlatformContent(platform)
    }

    fun requestUnlockAdultSection() {
        _showAdultAgePrompt.value = true
    }

    fun dismissAdultAgePrompt() {
        _showAdultAgePrompt.value = false
        val st = _platformState.value
        val isAdultSelected = st.category.equals("adult", ignoreCase = true) ||
            AdultPlatformCatalogHelper.isAdultPlatformRequest(
                platformName = st.selectedPlatform.name,
                category = st.selectedPlatform.category,
                platformId = st.selectedPlatform.id,
            )
        if (isAdultSelected && !PrefsStore.isAdultConfirmed()) {
            _platformState.value = st.copy(
                isLoading = false,
                infoMessage = "Confirm 18+ age verification to load ${st.selectedPlatform.name} categories.",
            )
        }
        pendingAdultFilter = false
    }

    fun confirmAdultAgeGate() {
        PrefsStore.setAdultConfirmed(true)
        _showAdultAgePrompt.value = false

        if (pendingAdultFilter) {
            pendingAdultFilter = false
            _categoryFilter.value = HomeCategoryFilter.ADULT
            if (cachedHomeRows.isEmpty() && allCatalogDefs.isEmpty()) {
                load()
            } else {
                applyCategoryFilter(HomeCategoryFilter.ADULT)
            }
        }

        val st = _platformState.value
        val target = pendingAdultPlatform ?: st.selectedPlatform.takeIf {
            st.category.equals("adult", ignoreCase = true) ||
                AdultPlatformCatalogHelper.isAdultPlatformRequest(it.name, it.category, it.id)
        }
        pendingAdultPlatform = null
        if (target != null) {
            _platformState.value = _platformState.value.copy(
                selectedPlatform = target,
                hasUserSelectedPlatform = true,
                infoMessage = null,
            )
            loadPlatformContent(target, forceRefresh = true)
        }
    }

    fun openPlatformModal() {
        _platformState.value = _platformState.value.copy(
            showModal = true,
            modalTab = "all",
            modalSearch = "",
        )
    }

    fun closePlatformModal() {
        _platformState.value = _platformState.value.copy(showModal = false)
    }

    fun setPlatformModalTab(tab: String) {
        _platformState.value = _platformState.value.copy(modalTab = tab)
    }

    fun setPlatformModalSearch(q: String) {
        _platformState.value = _platformState.value.copy(modalSearch = q)
    }

    fun openAddPlatformDialog() {
        _platformState.value = _platformState.value.copy(showAddModal = true)
    }

    fun closeAddPlatformDialog() {
        _platformState.value = _platformState.value.copy(showAddModal = false)
    }

    fun addCustomPlatform(name: String, category: String, badge: String, accentHex: Long) {
        val created = PrefsStore.addCustomPlatform(name, category, badge, accentHex) ?: return
        _platformState.value = _platformState.value.copy(
            showAddModal = false,
            category = category,
            selectedPlatform = created,
            hasUserSelectedPlatform = true,
        )
        selectPlatform(created)
    }

    fun removeCustomPlatform(id: String) {
        PrefsStore.removeCustomPlatform(id)
        if (_platformState.value.selectedPlatform.id == id) {
            val fallback = PRESET_STREAMING_PLATFORMS.first()
            _platformState.value = _platformState.value.copy(selectedPlatform = fallback)
            if (_platformState.value.hasUserSelectedPlatform) {
                loadPlatformContent(fallback)
            }
        }
    }

    fun retryPlatformCategory(categoryId: String) {
        val st = _platformState.value
        val platform = st.selectedPlatform
        if (AdultPlatformCatalogHelper.isAdultPlatformRequest(platform.name, platform.category, platform.id) &&
            !PrefsStore.isAdultConfirmed()
        ) {
            pendingAdultPlatform = platform
            _showAdultAgePrompt.value = true
            return
        }
        val def = st.categoryDefs.firstOrNull { it.id == categoryId } ?: return
        viewModelScope.launch {
            _platformState.value = _platformState.value.copy(
                loadingCategoryIds = _platformState.value.loadingCategoryIds + categoryId,
                categoryErrors = _platformState.value.categoryErrors - categoryId,
                infoMessage = null,
            )
            val res = try {
                Result.success(
                    repository.fetchPlatformCategoryRow(
                        platformName = platform.name,
                        category = platform.category,
                        platformId = platform.id,
                        def = def,
                        forceRefresh = true,
                    )
                )
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Result.failure(e)
            }
            applyPlatformCategoryUpdate(categoryId, res, defsOrder = _platformState.value.categoryDefs)
        }
    }

    private fun loadPlatformContent(platform: PlatformPreset, forceRefresh: Boolean = false) {
        platformJob?.cancel()
        val isAdultPlatform = AdultPlatformCatalogHelper.isAdultPlatformRequest(
            platformName = platform.name,
            category = platform.category,
            platformId = platform.id,
        )
        val defs = repository.getPlatformCategoryDefs(
            platformName = platform.name,
            category = platform.category,
            platformId = platform.id,
        )
        platformJob = viewModelScope.launch {
            _platformState.value = _platformState.value.copy(
                isLoading = true,
                categoryDefs = defs,
                categoryRows = emptyMap(),
                loadingCategoryIds = defs.map { it.id }.toSet(),
                categoryErrors = emptyMap(),
                items = emptyList(),
                infoMessage = null,
            )
            repository.fetchPlatformCategoriesProgressive(
                platformName = platform.name,
                category = platform.category,
                platformId = platform.id,
                forceRefresh = forceRefresh,
                maxConcurrency = 3,
            ) { categoryId, res ->
                applyPlatformCategoryUpdate(categoryId, res, defs)
            }
            _platformState.update { current ->
                val emptyAdultMsg = if (
                    isAdultPlatform &&
                    current.items.isEmpty() &&
                    current.categoryErrors.isEmpty()
                ) {
                    "No ${platform.name} titles returned from active addons/scrapers. Check Adult Repos / Addons in Settings or tap ${platform.name} to retry."
                } else {
                    current.infoMessage
                }
                current.copy(
                    isLoading = false,
                    loadingCategoryIds = emptySet(),
                    infoMessage = emptyAdultMsg,
                )
            }
        }
    }

    private fun applyPlatformCategoryUpdate(
        categoryId: String,
        res: Result<Catalog>,
        defsOrder: List<TmdbClient.PlatformCategoryDef>,
    ) {
        var latestCombined: List<Meta> = emptyList()
        _platformState.update { current ->
            val nextRows = current.categoryRows.toMutableMap()
            val nextErrors = current.categoryErrors.toMutableMap()
            res.fold(
                onSuccess = { cat ->
                    nextRows[categoryId] = cat
                    nextErrors.remove(categoryId)
                },
                onFailure = { err ->
                    nextErrors[categoryId] = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Load failed"
                },
            )
            val combinedItems = defsOrder
                .mapNotNull { nextRows[it.id] }
                .flatMap { it.safeItems }
                .distinctBy { it.tmdbId ?: it.id.ifBlank { it.displayTitle } }
            latestCombined = combinedItems
            val remaining = current.loadingCategoryIds - categoryId
            current.copy(
                categoryRows = nextRows,
                categoryErrors = nextErrors,
                loadingCategoryIds = remaining,
                items = combinedItems,
                isLoading = remaining.isNotEmpty(),
            )
        }
        val curUi = _uiState.value
        if (curUi is HomeUiState.Success && curUi.featured.isEmpty() && latestCombined.isNotEmpty()) {
            val fallbackHero = latestCombined.filter { !it.bestBackdrop.isNullOrBlank() }.take(8)
            if (fallbackHero.isNotEmpty()) {
                _uiState.value = curUi.copy(featured = fallbackHero)
            }
        }
    }

    // ─── Catalog "See More →" Explorer (Pagination + Film1K / AzNude / Search Filters) ───
    fun openCatalogExplorer(catalog: Catalog) {
        _explorerState.value = CatalogExplorerState(
            catalog = catalog,
            items = catalog.items,
            isLoading = true,
            page = 1,
        )
        fetchExplorerPage(page = 1)
    }

    fun closeCatalogExplorer() {
        explorerJob?.cancel()
        _explorerState.value = CatalogExplorerState()
    }

    fun updateExplorerSearch(query: String) {
        _explorerState.value = _explorerState.value.copy(searchQuery = query)
    }

    fun submitExplorerFilters(
        page: Int = 1,
        film1kCountry: String = _explorerState.value.film1kCountry,
        film1kYear: String = _explorerState.value.film1kYear,
        film1kClassic: String = _explorerState.value.film1kClassic,
        film1kCategory: String = _explorerState.value.film1kCategory,
        azSection: String = _explorerState.value.azSection,
        azLetter: String = _explorerState.value.azLetter,
    ) {
        _explorerState.value = _explorerState.value.copy(
            page = page.coerceAtLeast(1),
            film1kCountry = film1kCountry,
            film1kYear = film1kYear,
            film1kClassic = film1kClassic,
            film1kCategory = film1kCategory,
            azSection = azSection,
            azLetter = azLetter,
        )
        fetchExplorerPage(page.coerceAtLeast(1))
    }

    fun resetExplorerFilters() {
        _explorerState.value = _explorerState.value.copy(
            searchQuery = "",
            film1kCountry = "all",
            film1kYear = "all",
            film1kClassic = "all",
            film1kCategory = "all",
            azSection = "recent",
            azLetter = "",
            page = 1,
        )
        fetchExplorerPage(1)
    }

    private fun fetchExplorerPage(page: Int) {
        val st = _explorerState.value
        val catalog = st.catalog ?: return
        val addonId = catalog.addonId ?: return
        explorerJob?.cancel()
        explorerJob = viewModelScope.launch {
            _explorerState.value = _explorerState.value.copy(isLoading = true)
            val extra = buildMap<String, String> {
                put("page", page.toString())
                if (st.searchQuery.isNotBlank()) put("search", st.searchQuery.trim())
                if (st.film1kCountry != "all") put("country", st.film1kCountry)
                if (st.film1kYear != "all") put("year", st.film1kYear)
                if (st.film1kClassic != "all") put("classic", st.film1kClassic)
                if (st.film1kCategory != "all") put("category", st.film1kCategory)
                if (st.azSection.isNotBlank()) put("section", st.azSection)
                if (st.azLetter.isNotBlank()) put("letter", st.azLetter)
            }
            val fullItems = runCatching {
                repository.fetchCatalogItems(addonId, catalog.type, catalog.id, extra)
            }.getOrNull()
            _explorerState.value = _explorerState.value.copy(
                items = fullItems ?: if (page == 1) catalog.items else emptyList(),
                isLoading = false,
            )
        }
    }

    // ─── Grouped CloudStream Repo Modal ───
    fun openRepoGroupModal(catalog: Catalog) {
        val groupTitle = catalog.groupName ?: catalog.addonName ?: return
        val matching = allCatalogDefs.filter {
            (it.groupName ?: it.addonName) == groupTitle
        }.ifEmpty { listOf(catalog) }
        _repoGroupModal.value = groupTitle to matching
    }

    fun closeRepoGroupModal() {
        _repoGroupModal.value = null
    }

    fun removeContinueWatching(id: String) {
        PrefsStore.removeWatchProgress(id)
    }

    private fun isAdultCatalog(cat: Catalog): Boolean = cat.isAdult
}
