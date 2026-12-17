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
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.remote.DirectSiteScrapers
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.startup.AppStartupCoordinator
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.NetworkUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
    val azSection: String = "daily",
    val azLetter: String = "",
    val azCategory: String = "all",
    val azDateSlug: String = "",
    val azCountry: String = "all",
    val azDailyDates: List<Pair<String, String>> = emptyList(),
)

class HomeViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _categoryFilter = MutableStateFlow(HomeCategoryFilter.ALL)
    val categoryFilter: StateFlow<HomeCategoryFilter> = _categoryFilter.asStateFlow()

    private val _showAllAdultCatalogs = MutableStateFlow(false)
    val showAllAdultCatalogs: StateFlow<Boolean> = _showAllAdultCatalogs.asStateFlow()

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
                if (!cachedSnapshot.isStale) {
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

            // Brief yield so first Home frame commits smoothly without blocking startup resource loading
            AppStartupCoordinator.awaitFirstHomeFrame(timeoutMs = 180L)
            if (cachedHomeRows.isNotEmpty()) {
                prewarmHomeMeta(cachedHomeRows)
            }

            if (forceRefresh) {
                withContext(Dispatchers.IO) {
                    HttpCacheRepository.invalidateKind(CacheKind.CATALOG)
                    PersistentApiCache.invalidateNamespace("home_snapshot")
                    PersistentApiCache.invalidateNamespace("cs_catalog")
                }
                if (_platformState.value.hasUserSelectedPlatform) {
                    loadPlatformContent(_platformState.value.selectedPlatform)
                }
            }

            val networkForce = forceRefresh || (cachedSnapshot?.isStale == true)
            try {
                cloudStreamDefs = emptyList()
                val cachedIptvCount = withContext(Dispatchers.IO) {
                    LocalSourcesStore.getCachedIptvChannels().size
                }
                liveTvCount = cachedIptvCount

                val (homeRows, catalogDefs) = coroutineScope {
                    val homeDeferred = async { repository.fetchCatalogRows(forceRefresh = networkForce) }
                    val defsDeferred = async {
                        runCatching { repository.fetchAllCatalogDefinitions(forceRefresh = networkForce) }.getOrDefault(emptyList())
                    }
                    val loadedRows = homeDeferred.await()
                    if (loadedRows.isNotEmpty() || cachedHomeRows.isEmpty()) {
                        cachedHomeRows = loadedRows
                        applyCategoryFilter(_categoryFilter.value, isUpdatingRows = true)
                        AppStartupCoordinator.markHomeDataReady(
                            fromCache = false,
                            rowCount = cachedHomeRows.size + allCatalogDefs.size,
                        )
                    }
                    val loadedDefs = defsDeferred.await()
                    loadedRows to loadedDefs
                }
                val filteredDefs = catalogDefs.filterNot { it.isSearchRequired }
                if (homeRows.isNotEmpty() || filteredDefs.isNotEmpty() || cachedHomeRows.isEmpty()) {
                    cachedHomeRows = homeRows
                    allCatalogDefs = filteredDefs
                    liveTvCount = cachedIptvCount
                    withContext(Dispatchers.IO) {
                        repository.saveHomeSnapshot(homeRows, filteredDefs, cachedIptvCount)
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
        if (_categoryFilter.value == filter && _uiState.value is HomeUiState.Success) return
        _categoryFilter.value = filter
        if (cachedHomeRows.isEmpty() && allCatalogDefs.isEmpty() &&
            filter != HomeCategoryFilter.CLOUDSTREAM && filter != HomeCategoryFilter.ADULT
        ) {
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
            val allAdultDefs = allCatalogDefs.filter { isAdultCatalog(it) }
            val homeMap = cachedHomeRows.associateBy { it.catalogKey }

            val selectedRows: List<Catalog> = when (filter) {
                HomeCategoryFilter.ALL -> {
                    val hasSaved = PrefsStore.hasSavedHomeSections()
                    val savedKeys = PrefsStore.getEnabledHomeSections()
                    val activeDefKeys = allCatalogDefs.map { it.catalogKey }.toSet()
                    val matchingSavedKeys = savedKeys.filter { it in activeDefKeys }
                    val defaultCinemetaRows = sortDefaultAllRows(cachedHomeRows)
                    when {
                        hasSaved && savedKeys.isEmpty() -> emptyList()
                        hasSaved && matchingSavedKeys.isNotEmpty() -> {
                            val defMap = allCatalogDefs.associateBy { it.catalogKey }
                            val targetDefs = matchingSavedKeys.mapNotNull { defMap[it] }
                                .filterNot { isAdultCatalog(it) }
                            if (targetDefs.isNotEmpty()) hydrateCatalogDefs(targetDefs, homeMap)
                            else defaultCinemetaRows
                        }
                        defaultCinemetaRows.isNotEmpty() -> defaultCinemetaRows
                        else -> {
                            val cinemetaDefs = allCatalogDefs.filter {
                                DefaultHomeCatalogPolicy.isCinemetaCatalog(it) && !isAdultCatalog(it) && !it.hasRequiredExtra
                            }.take(8)
                            if (cinemetaDefs.isNotEmpty()) hydrateCatalogDefs(cinemetaDefs, homeMap)
                            else emptyList()
                        }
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
                    val resolvedAdultDefs = if (allAdultDefs.isNotEmpty()) {
                        allAdultDefs
                    } else {
                        val fetchedCsDefs = runCatching {
                            repository.fetchCloudStreamCatalogDefinitions()
                        }.getOrDefault(emptyList())
                        if (fetchedCsDefs.isNotEmpty()) {
                            allCatalogDefs = (allCatalogDefs + fetchedCsDefs).distinctBy { it.catalogKey }
                        }
                        allCatalogDefs.filter { isAdultCatalog(it) }
                    }
                    val targetDefs = if (_showAllAdultCatalogs.value) {
                        AdultCatalogPolicy.sortPinnedFirst(resolvedAdultDefs)
                    } else {
                        AdultCatalogPolicy.featuredCatalogs(resolvedAdultDefs)
                    }
                    val featuredRows = if (targetDefs.isNotEmpty()) {
                        hydrateCatalogDefs(targetDefs, homeMap)
                    } else emptyList()
                    if (featuredRows.isNotEmpty()) {
                        featuredRows
                    } else {
                        // Featured scrapers returned nothing (site unreachable/blocked):
                        // fall back to every adult catalog so defaults still show.
                        val allRows = hydrateCatalogDefs(
                            AdultCatalogPolicy.sortPinnedFirst(resolvedAdultDefs).take(16),
                            homeMap,
                        )
                        AppLogger.addon(
                            "ADULT filter defs=${resolvedAdultDefs.size} featuredDefs=${targetDefs.size} " +
                                "featuredRows=${featuredRows.size} fallbackRows=${allRows.size} showAll=${_showAllAdultCatalogs.value}"
                        )
                        if (allRows.isNotEmpty()) allRows
                        else AdultCatalogPolicy.sortPinnedFirst(cachedHomeRows.filter { isAdultCatalog(it) })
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
            val featured = (selectedRows.ifEmpty { cachedHomeRows })
                .flatMap { it.safeItems }
                .filter { !it.bestBackdrop.isNullOrBlank() }
                .distinctBy { it.id.ifBlank { it.displayTitle } }
                .take(8)

            _uiState.value = HomeUiState.Success(
                rows = selectedRows,
                featured = featured,
                movies = allItems,
                totalCatalogCount = allCatalogDefs.size.coerceAtLeast(cachedHomeRows.size),
                totalAdultCatalogCount = allCatalogDefs.count { isAdultCatalog(it) },
                liveTvChannelCount = liveTvCount,
                isUpdatingRows = isUpdatingRows,
            )
        }
    }

    private suspend fun hydrateCatalogDefs(
        defs: List<Catalog>,
        homeMap: Map<String, Catalog>,
    ): List<Catalog> = supervisorScope {
        val todayLabel = SimpleDateFormat("d MMMM yyyy", Locale.US).format(Date())
        defs.map { def ->
            async {
                val cached = homeMap[def.catalogKey]
                val hydrated = if (cached != null && cached.safeItems.isNotEmpty()) {
                    cached
                } else {
                    val addonId = def.addonId.orEmpty()
                    val items = if (addonId.isNotBlank()) {
                        withTimeoutOrNull(7_000L) {
                            runCatching { repository.fetchCatalogItems(addonId, def.type, def.id) }
                                .getOrDefault(emptyList())
                        } ?: emptyList()
                    } else emptyList()
                    def.copy(items = items)
                }
                // AzNude rows get exact website upload date for daily feed and Trending title for trending row.
                val effectiveDateLabel = if (hydrated.addonId.orEmpty().contains("aznude", true) || hydrated.name.contains("aznude", true)) {
                    DirectSiteScrapers.latestAzNudeDateLabel
                        ?: hydrated.safeItems.firstOrNull()?.character
                            ?.substringBefore(" • AZNude")
                            ?.trim()
                            ?.takeIf { it.isNotBlank() && !it.equals("Movie", true) && !it.equals("Actress", true) }
                        ?: runCatching { DirectSiteScrapers.fetchAzNudeDailyPlaylists().firstOrNull()?.dateLabel }.getOrNull()
                        ?: todayLabel
                } else {
                    todayLabel
                }
                val title = AdultCatalogPolicy.azNudeRowTitle(hydrated, effectiveDateLabel)
                if (title != hydrated.name) hydrated.copy(name = title) else hydrated
            }
        }.awaitAll().filter { it.safeItems.isNotEmpty() }
    }

    // ─── Streaming Platforms Shelf & Modal ───
    fun selectPlatformCategory(category: String) {
        val combined = allPlatforms.value
        val filtered = if (category == "all") combined else combined.filter { it.category == category }
        val first = filtered.firstOrNull() ?: combined.first()
        val wasSelected = _platformState.value.hasUserSelectedPlatform
        _platformState.value = _platformState.value.copy(category = category, selectedPlatform = first)
        if (wasSelected) {
            loadPlatformContent(first)
        }
    }

    fun selectPlatform(platform: PlatformPreset) {
        _platformState.value = _platformState.value.copy(
            selectedPlatform = platform,
            hasUserSelectedPlatform = true,
        )
        loadPlatformContent(platform)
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
        loadPlatformContent(created)
    }

    fun removeCustomPlatform(id: String) {
        PrefsStore.removeCustomPlatform(id)
        if (_platformState.value.selectedPlatform.id == id) {
            val fallback = PRESET_STREAMING_PLATFORMS.first()
            val wasSelected = _platformState.value.hasUserSelectedPlatform
            _platformState.value = _platformState.value.copy(selectedPlatform = fallback)
            if (wasSelected) {
                loadPlatformContent(fallback)
            }
        }
    }

    private fun loadPlatformContent(platform: PlatformPreset) {
        platformJob?.cancel()
        _platformState.value = _platformState.value.copy(items = emptyList(), isLoading = true)
        platformJob = viewModelScope.launch {
            delay(160)
            val items = try {
                repository.fetchPlatformContent(
                    platformName = platform.name,
                    category = platform.category,
                    platformId = platform.id,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                emptyList()
            }
            if (_platformState.value.selectedPlatform.id == platform.id) {
                _platformState.value = _platformState.value.copy(items = items, isLoading = false)
            }
        }
    }

    // ─── Catalog "See More →" Explorer (Pagination + Film1K / AzNude / Search Filters) ───
    fun openCatalogExplorer(catalog: Catalog) {
        val isAzNude = catalog.addonId?.contains("aznude", true) == true ||
            catalog.addonName?.contains("aznude", true) == true ||
            catalog.pluginName?.contains("aznude", true) == true ||
            catalog.id.contains("aznude", true) ||
            catalog.name.contains("aznude", true) ||
            catalog.name.startsWith("Videos Added on", true)
        val initialAzSection = if (isAzNude && AdultCatalogPolicy.azSectionOf(catalog) == "trending") {
            "trending"
        } else {
            "daily"
        }
        _explorerState.value = CatalogExplorerState(
            catalog = catalog,
            items = catalog.items,
            isLoading = true,
            page = 1,
            azSection = initialAzSection,
        )
        if (isAzNude) {
            viewModelScope.launch {
                val refs = runCatching { DirectSiteScrapers.fetchAzNudeDailyPlaylists() }.getOrDefault(emptyList())
                if (refs.isNotEmpty() && _explorerState.value.catalog?.catalogKey == catalog.catalogKey) {
                    _explorerState.value = _explorerState.value.copy(
                        azDailyDates = refs.map { it.slug to it.dateLabel },
                    )
                }
            }
        }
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
        azCategory: String = _explorerState.value.azCategory,
        azDateSlug: String = _explorerState.value.azDateSlug,
        azCountry: String = _explorerState.value.azCountry,
    ) {
        _explorerState.value = _explorerState.value.copy(
            page = page.coerceAtLeast(1),
            film1kCountry = film1kCountry,
            film1kYear = film1kYear,
            film1kClassic = film1kClassic,
            film1kCategory = film1kCategory,
            azSection = azSection,
            azLetter = azLetter,
            azCategory = azCategory,
            azDateSlug = azDateSlug,
            azCountry = azCountry,
        )
        fetchExplorerPage(page.coerceAtLeast(1))
    }

    fun resetExplorerFilters() {
        val cat = _explorerState.value.catalog
        val defaultAzSection = if (cat != null && AdultCatalogPolicy.azSectionOf(cat) == "trending") "trending" else "daily"
        _explorerState.value = _explorerState.value.copy(
            searchQuery = "",
            film1kCountry = "all",
            film1kYear = "all",
            film1kClassic = "all",
            film1kCategory = "all",
            azSection = defaultAzSection,
            azLetter = "",
            azCategory = "all",
            azDateSlug = "",
            azCountry = "all",
            page = 1,
        )
        fetchExplorerPage(1)
    }

    private fun fetchExplorerPage(page: Int) {
        val st = _explorerState.value
        val catalog = st.catalog ?: return
        val addonId = catalog.addonId ?: return
        val isAzNude = addonId.contains("aznude", true) ||
            catalog.addonName?.contains("aznude", true) == true ||
            catalog.pluginName?.contains("aznude", true) == true ||
            catalog.id.contains("aznude", true) ||
            catalog.name.contains("aznude", true) ||
            catalog.name.startsWith("Videos Added on", true)
        explorerJob?.cancel()
        explorerJob = viewModelScope.launch {
            _explorerState.value = _explorerState.value.copy(isLoading = true)
            val extra = buildMap<String, String> {
                put("page", page.toString())
                if (st.searchQuery.isNotBlank()) put("search", st.searchQuery.trim())
                if (isAzNude) {
                    if (st.azSection.isNotBlank()) put("section", st.azSection)
                    if (st.azLetter.isNotBlank()) put("letter", st.azLetter)
                    if (st.azCategory != "all") put("category", st.azCategory)
                    if (st.azDateSlug.isNotBlank()) put("dateSlug", st.azDateSlug)
                    if (st.azCountry != "all") put("country", st.azCountry)
                } else {
                    if (st.film1kCountry != "all") put("country", st.film1kCountry)
                    if (st.film1kYear != "all") put("year", st.film1kYear)
                    if (st.film1kClassic != "all") put("classic", st.film1kClassic)
                    if (st.film1kCategory != "all") put("category", st.film1kCategory)
                }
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

    private fun sortDefaultAllRows(rows: List<Catalog>): List<Catalog> =
        DefaultHomeCatalogPolicy.selectDefaultAllRows(rows)

    private fun isAdultCatalog(cat: Catalog): Boolean = cat.isAdult
}
