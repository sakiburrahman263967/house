package com.sakib.mymoviehouse.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.LocalCloudstreamProxy
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.model.AddIptvPlaylistRequest
import com.sakib.mymoviehouse.data.model.AddonHealthItem
import com.sakib.mymoviehouse.data.model.AddonInfo
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.EmbyServerConfig
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import com.sakib.mymoviehouse.data.model.ProviderResourceItem
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.remote.StremioAddonManager
import android.content.Context
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.download.DownloadSelfTestCompareResult
import com.sakib.mymoviehouse.download.DownloadSelfTestEngine
import com.sakib.mymoviehouse.download.DownloadSelfTestReport
import com.sakib.mymoviehouse.download.DownloadSelfTestStepResult
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AdminTab(val label: String) {
    ADD_IMPORT("Add & Import"),
    PROVIDERS("Providers & Resources"),
    INSTALLED_ADDONS("Installed Addons"),
    LIVE_TV("Live TV"),
    CLOUDSTREAM("CloudStream"),
    TMDB("TMDB Settings"),
    HOME_CATALOG("Home Catalog"),
}

enum class SettingsGroup(
    val id: String,
    val label: String,
    val subtitle: String,
    val sectionIds: List<String>,
) {
    PLAYBACK_TRAILERS(
        id = "grp_playback_trailers",
        label = "Playback, Trailers & Storage",
        subtitle = "Quality & Audio • Autoplay Trailers • Cache, Storage & Watchlist",
        sectionIds = listOf("sec_playback_quality", "sec_trailer_settings", "sec_local_storage"),
    ),
    ADDONS_PROVIDERS(
        id = "grp_addons_providers",
        label = "Addons & Stream Sources",
        subtitle = "Install Custom Addon • Presets • Installed Addons • Providers",
        sectionIds = listOf("sec_install_addon", "sec_quick_presets", "sec_installed_addons", "sec_unified_providers"),
    ),
    CLOUDSTREAM_SERVERS(
        id = "grp_cloudstream_servers",
        label = "CloudStream, FTP & Emby Servers",
        subtitle = "CloudStream Engine • BDIX Repos • FTP Scanners • Emby Servers",
        sectionIds = listOf("sec_cs_engine", "sec_cs_repos", "sec_ftp_servers", "sec_emby_servers"),
    ),
    LIVE_TV_HOME(
        id = "grp_livetv_home",
        label = "Live TV, TMDB & Home Catalog",
        subtitle = "IPTV Playlists • TMDB API Key • Home Catalog Sections",
        sectionIds = listOf("sec_iptv_manager", "sec_tmdb_config", "sec_home_catalogs"),
    ),
    DOWNLOADS(
        id = "grp_downloads",
        label = "Multi-Connection Downloads",
        subtitle = "Quality • 1-16 Connections • Speed Limit • Wi-Fi + Mobile • Storage",
        sectionIds = listOf("sec_downloads_engine"),
    ),
    DEVELOPER(
        id = "grp_developer",
        label = "Developer & Diagnostics",
        subtitle = "Trailer Debug • Cache Stats • Download Engine Self-Test & Compare",
        sectionIds = listOf("sec_developer_trailer", "sec_developer_cache", "sec_developer_selftest"),
    );


    companion object {
        fun buildInitialExpandedMap(): Map<String, Boolean> {
            val map = LinkedHashMap<String, Boolean>()
            entries.forEach { group ->
                group.sectionIds.forEachIndexed { index, secId ->
                    val defaultExpanded = index == 0
                    map[secId] = PrefsStore.isSectionExpanded(secId, default = defaultExpanded)
                }
            }
            return map
        }

        val allSectionIds: List<String> by lazy { entries.flatMap { it.sectionIds } }
    }
}

data class SettingsUiState(
    val activeTab: AdminTab = AdminTab.ADD_IMPORT,
    val activeGroup: SettingsGroup? = null,
    val sectionExpandedMap: Map<String, Boolean> = SettingsGroup.buildInitialExpandedMap(),
    val autoplayTrailers: Boolean = PrefsStore.isAutoplayTrailers(),
    val trailerSoundMuted: Boolean = PrefsStore.isTrailerSoundMuted(),
    val statusMessage: String? = null,
    val isStatusError: Boolean = false,
    val isSubmitting: Boolean = false,
    // TMDB
    val tmdbKeyInput: String = PrefsStore.getTmdbApiKey(),
    val savedTmdbKey: String = PrefsStore.getTmdbApiKey(),
    val tmdbMessage: String? = null,
    val isTmdbError: Boolean = false,
    val isSavingTmdb: Boolean = false,
    // Installed Addons
    val addons: List<AddonInfo> = emptyList(),
    val addonHealthMap: Map<String, AddonHealthItem> = emptyMap(),
    val isRefreshingAddons: Boolean = false,
    // Unified Providers & Resources
    val providerResources: List<ProviderResourceItem> = emptyList(),
    val providerSearch: String = "",
    val providerFilter: String = "all", // all | active | disabled | stremio | bdix | cloudstream
    // Live TV / IPTV
    val iptvPlaylists: List<IptvPlaylist> = emptyList(),
    val iptvChannelCount: Int = 0,
    val isRefreshingIptv: Boolean = false,
    // CloudStream & FTP/Emby
    val csRepos: List<CloudStreamRepo> = emptyList(),
    val csMasterEnabled: Boolean = true,
    val expandedRepoId: String? = null,
    val csPluginSearch: String = "",
    val loadedCs3Keys: Set<String> = emptySet(),
    val loadingCs3Key: String? = null,
    val ftpServers: List<String> = emptyList(),
    val embyServers: List<EmbyServerConfig> = emptyList(),
    val localProxyUrl: String = LocalCloudstreamProxy.baseUrl,
    val isLocalProxyRunning: Boolean = LocalCloudstreamProxy.isRunning,
    // Home Catalog Sections (grouped accordions, NO 16-item cap)
    val allCatalogs: List<Catalog> = emptyList(),
    val enabledSectionKeys: Set<String> = emptySet(),
    val expandedCatalogGroups: Set<String> = emptySet(),
    val catalogSourceFilter: String = "all", // all | tmdb | stremio | cloudstream | adult
    val isLoadingCatalogs: Boolean = false,
    val catalogMessage: String? = null,
    val sectionSearch: String = "",
    // Persistent API/Addon/Resource Cache
    val apiCacheEntryCount: Int = 0,
    val apiCacheBytes: Long = 0L,
) {
    val filteredProviders: List<ProviderResourceItem>
        get() {
            val q = providerSearch.trim().lowercase()
            return providerResources.filter { item ->
                val filterOk = when (providerFilter) {
                    "active" -> item.enabled
                    "disabled" -> !item.enabled
                    "stremio" -> item.category == "stremio"
                    "bdix" -> item.category == "bdix"
                    "cloudstream" -> item.category == "cloudstream"
                    else -> true
                }
                val searchOk = q.isEmpty() ||
                    item.name.lowercase().contains(q) ||
                    item.groupName.lowercase().contains(q) ||
                    item.description.lowercase().contains(q)
                filterOk && searchOk
            }
        }
}

class SettingsViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    val preferredQuality: StateFlow<String> = PrefsStore.preferredQuality
    val preferredAudio: StateFlow<String> = PrefsStore.preferredAudio
    val playbackMode: StateFlow<String> = PrefsStore.playbackMode
    val watchlistCount: StateFlow<List<com.sakib.mymoviehouse.data.model.Meta>> = PrefsStore.watchlist
    val progressCount: StateFlow<List<com.sakib.mymoviehouse.data.model.WatchProgress>> = PrefsStore.continueWatching
    val trailerDebugEnabled: StateFlow<Boolean> = PrefsStore.trailerDebugEnabled

    // Download engine preferences
    val downloadQuality: StateFlow<String> = PrefsStore.downloadQuality
    val downloadAudio: StateFlow<String> = PrefsStore.downloadAudio
    val downloadConnections: StateFlow<Int> = PrefsStore.downloadConnections
    val downloadSimultaneous: StateFlow<Int> = PrefsStore.downloadSimultaneous
    val downloadSpeedLimitKbps: StateFlow<Long> = PrefsStore.downloadSpeedLimitKbps
    val downloadWifiOnly: StateFlow<Boolean> = PrefsStore.downloadWifiOnly
    val downloadAllowMobile: StateFlow<Boolean> = PrefsStore.downloadAllowMobile
    val downloadMultiNetworkBoost: StateFlow<Boolean> = PrefsStore.downloadMultiNetworkBoost
    val downloadUseLegacyEngine: StateFlow<Boolean> = PrefsStore.downloadUseLegacyEngine
    val downloadRetryCount: StateFlow<Int> = PrefsStore.downloadRetryCount
    val downloadStallTimeout: StateFlow<Int> = PrefsStore.downloadStallTimeout
    val downloadStorageLocation: StateFlow<String> = PrefsStore.downloadStorageLocation
    val downloadWifiOnlyHosts: StateFlow<Set<String>> = PrefsStore.downloadWifiOnlyHosts
    val downloadEngine: StateFlow<String> = PrefsStore.downloadEngine
    val downloadTestUrl: StateFlow<String> = PrefsStore.downloadTestUrl

    // HTTP Cache & Prefetch preferences
    val cacheMaxSizeMb: StateFlow<Int> = PrefsStore.cacheMaxSizeMb
    val cacheCatalogMinutes: StateFlow<Int> = PrefsStore.cacheCatalogMinutes
    val cacheMetaHours: StateFlow<Int> = PrefsStore.cacheMetaHours
    val cacheStreamsMinutes: StateFlow<Int> = PrefsStore.cacheStreamsMinutes
    val cacheSubtitlesHours: StateFlow<Int> = PrefsStore.cacheSubtitlesHours
    val cacheCreditsHours: StateFlow<Int> = PrefsStore.cacheCreditsHours
    val cacheTrailerHours: StateFlow<Int> = PrefsStore.cacheTrailerHours
    val prefetchWifiOnly: StateFlow<Boolean> = PrefsStore.prefetchWifiOnly
    val prefetchStreamsOnSeason: StateFlow<Boolean> = PrefsStore.prefetchStreamsOnSeason

    private val _cacheStats = MutableStateFlow(HttpCacheEngine.CacheStatsSnapshot())
    val cacheStats: StateFlow<HttpCacheEngine.CacheStatsSnapshot> = _cacheStats.asStateFlow()

    private val _isSelfTesting = MutableStateFlow(false)
    val isSelfTesting: StateFlow<Boolean> = _isSelfTesting.asStateFlow()

    private val _selfTestReport = MutableStateFlow<DownloadSelfTestReport?>(null)
    val selfTestReport: StateFlow<DownloadSelfTestReport?> = _selfTestReport.asStateFlow()

    private val _selfTestSteps = MutableStateFlow<List<DownloadSelfTestStepResult>>(emptyList())
    val selfTestSteps: StateFlow<List<DownloadSelfTestStepResult>> = _selfTestSteps.asStateFlow()

    private val _compareResult = MutableStateFlow<DownloadSelfTestCompareResult?>(null)
    val compareResult: StateFlow<DownloadSelfTestCompareResult?> = _compareResult.asStateFlow()

    private val _compareStatusText = MutableStateFlow<String?>(null)
    val compareStatusText: StateFlow<String?> = _compareStatusText.asStateFlow()

    init {
        loadLocalConfig()
    }

    fun selectAdminTab(tab: AdminTab) {
        _uiState.value = _uiState.value.copy(activeTab = tab, statusMessage = null, isStatusError = false)
    }

    fun openGroup(group: SettingsGroup?) {
        _uiState.value = _uiState.value.copy(activeGroup = group, statusMessage = null, isStatusError = false)
    }

    fun toggleSectionExpanded(sectionId: String, defaultExpanded: Boolean = false) {
        val current = _uiState.value.sectionExpandedMap[sectionId]
            ?: PrefsStore.isSectionExpanded(sectionId, defaultExpanded)
        val next = !current
        PrefsStore.setSectionExpanded(sectionId, next)
        _uiState.value = _uiState.value.copy(
            sectionExpandedMap = _uiState.value.sectionExpandedMap + (sectionId to next),
        )
    }

    fun toggleAllSections(targetIds: List<String>) {
        if (targetIds.isEmpty()) return
        val map = _uiState.value.sectionExpandedMap.toMutableMap()
        val anyExpanded = targetIds.any { id -> map[id] == true }
        val targetState = !anyExpanded
        targetIds.forEach { id ->
            PrefsStore.setSectionExpanded(id, targetState)
            map[id] = targetState
        }
        _uiState.value = _uiState.value.copy(sectionExpandedMap = map)
    }

    fun setAutoplayTrailers(enabled: Boolean) {
        PrefsStore.setAutoplayTrailers(enabled)
        _uiState.value = _uiState.value.copy(autoplayTrailers = enabled)
    }

    fun setTrailerSoundMuted(muted: Boolean) {
        PrefsStore.setTrailerSoundMuted(muted)
        _uiState.value = _uiState.value.copy(trailerSoundMuted = muted)
    }

    fun setTrailerDebugEnabled(enabled: Boolean) {
        PrefsStore.setTrailerDebugEnabled(enabled)
    }

    fun loadLocalConfig() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoadingCatalogs = true)
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val (config, catalogs, cs, providers, iptvRes) = coroutineScope {
                        val cfg = async { repository.fetchConfig() }
                        val cats = async { runCatching { repository.fetchAllCatalogDefinitions() }.getOrDefault(emptyList()) }
                        val cRes = async { runCatching { repository.fetchCloudStreamRepos() }.getOrNull() }
                        val pList = async { runCatching { repository.fetchUnifiedProviderResources() }.getOrDefault(emptyList()) }
                        val iptv = async { runCatching { repository.fetchIptvChannels() }.getOrNull() }
                        FiveTuple(cfg.await(), cats.await(), cRes.await(), pList.await(), iptv.await())
                    }
                    val hasSaved = PrefsStore.hasSavedHomeSections()
                    val savedSections = PrefsStore.getEnabledHomeSections()
                    val browseable = catalogs
                        .filterNot { it.isSearchRequired }
                        .distinctBy { it.catalogKey }
                    val effectiveKeys = if (hasSaved) {
                        savedSections.toSet()
                    } else {
                        browseable.filterNot { isAdultCatalogDef(it) }.take(12).map { it.catalogKey }.toSet()
                    }
                    val defaultExpanded = browseable.map { catalogGroupName(it) }.distinct().take(1).toSet()
                    val addons = runCatching { repository.fetchAddons() }.getOrDefault(emptyList())
                    val playlists = runCatching { repository.fetchIptvPlaylists() }.getOrDefault(emptyList())
                    val loadedCs3 = runCatching { repository.getLoadedCs3Keys() }.getOrDefault(emptySet())
                    val ftps = runCatching { repository.fetchFtpServers() }.getOrDefault(emptyList())
                    val embys = runCatching { repository.fetchEmbyServers() }.getOrDefault(emptyList())
                    val httpStats = runCatching { HttpCacheRepository.getStatsSnapshot() }
                        .getOrDefault(HttpCacheEngine.CacheStatsSnapshot())
                    _cacheStats.value = httpStats

                    SettingsLoadedSnapshot(
                        config = config,
                        addons = addons,
                        providers = providers,
                        playlists = playlists,
                        iptvTotal = iptvRes?.total ?: 0,
                        csRepos = cs?.repos ?: emptyList(),
                        csMasterEnabled = cs?.masterEnabled ?: true,
                        loadedCs3Keys = loadedCs3,
                        ftpServers = ftps,
                        embyServers = embys,
                        browseable = browseable,
                        effectiveKeys = effectiveKeys,
                        defaultExpanded = defaultExpanded,
                        apiCacheEntryCount = httpStats.totalEntries,
                        apiCacheBytes = httpStats.totalBytes,
                    )
                }

                _uiState.value = _uiState.value.copy(
                    savedTmdbKey = loaded.config.tmdbApiKey.orEmpty(),
                    tmdbKeyInput = loaded.config.tmdbApiKey.orEmpty(),
                    addons = loaded.addons,
                    providerResources = loaded.providers,
                    iptvPlaylists = loaded.playlists,
                    iptvChannelCount = loaded.iptvTotal,
                    csRepos = loaded.csRepos,
                    csMasterEnabled = loaded.csMasterEnabled,
                    loadedCs3Keys = loaded.loadedCs3Keys,
                    ftpServers = loaded.ftpServers,
                    embyServers = loaded.embyServers,
                    localProxyUrl = LocalCloudstreamProxy.baseUrl,
                    isLocalProxyRunning = LocalCloudstreamProxy.isRunning,
                    allCatalogs = loaded.browseable,
                    enabledSectionKeys = loaded.effectiveKeys,
                    expandedCatalogGroups = loaded.defaultExpanded,
                    apiCacheEntryCount = loaded.apiCacheEntryCount,
                    apiCacheBytes = loaded.apiCacheBytes,
                    isLoadingCatalogs = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoadingCatalogs = false,
                    catalogMessage = ApiErrorParser.format(e, "Could not load configuration"),
                )
            }
        }
    }

    private data class SettingsLoadedSnapshot(
        val config: com.sakib.mymoviehouse.data.model.AppConfig,
        val addons: List<AddonInfo>,
        val providers: List<ProviderResourceItem>,
        val playlists: List<IptvPlaylist>,
        val iptvTotal: Int,
        val csRepos: List<CloudStreamRepo>,
        val csMasterEnabled: Boolean,
        val loadedCs3Keys: Set<String>,
        val ftpServers: List<String>,
        val embyServers: List<EmbyServerConfig>,
        val browseable: List<Catalog>,
        val effectiveKeys: Set<String>,
        val defaultExpanded: Set<String>,
        val apiCacheEntryCount: Int,
        val apiCacheBytes: Long,
    )

    private data class FiveTuple<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

    // ─── Add & Import + Installed Addons ───
    fun installAddon(url: String, name: String? = null) {
        val clean = url.trim()
        if (clean.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Enter a Stremio/Nuvio manifest URL.", isStatusError = true)
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true, statusMessage = null, isStatusError = false)
            try {
                AppLogger.addon("SettingsViewModel.installAddon -> host=${AppLogger.maskUrl(clean)}")
                val installed = repository.addAddon(clean, name)
                val (providers, browseable) = coroutineScope {
                    val p = async { repository.fetchUnifiedProviderResources() }
                    val c = async {
                        runCatching { repository.fetchAllCatalogDefinitions() }
                            .getOrDefault(emptyList())
                            .filterNot { it.isSearchRequired }
                            .distinctBy { it.catalogKey }
                    }
                    p.await() to c.await()
                }
                val effectiveKeys = if (PrefsStore.hasSavedHomeSections()) {
                    PrefsStore.getEnabledHomeSections().toSet()
                } else {
                    browseable.filterNot { isAdultCatalogDef(it) }.take(12).map { it.catalogKey }.toSet()
                }
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    addons = repository.fetchAddons(),
                    providerResources = providers,
                    allCatalogs = browseable,
                    enabledSectionKeys = effectiveKeys,
                    statusMessage = "Installed addon: ${installed.name}",
                    isStatusError = false,
                )
            } catch (e: Exception) {
                AppLogger.addonError("SettingsViewModel.installAddon failed: ${e.localizedMessage}", e)
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    statusMessage = ApiErrorParser.format(e, "Addon install failed"),
                    isStatusError = true,
                )
            }
        }
    }

    fun toggleAddon(id: String) {
        runCatching { repository.toggleAddon(id) }
        refreshProviderSnapshot()
    }

    fun removeAddon(id: String) {
        repository.removeAddon(id)
        refreshProviderSnapshot("Addon removed.")
    }

    fun refreshAddonsHealth() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRefreshingAddons = true)
            try {
                val updated = repository.refreshAddons()
                val health = repository.fetchAddonsHealth(forceRefresh = true)
                val browseable = runCatching { repository.fetchAllCatalogDefinitions(forceRefresh = true) }
                    .getOrDefault(_uiState.value.allCatalogs)
                    .filterNot { it.isSearchRequired }
                    .distinctBy { it.catalogKey }
                _uiState.value = _uiState.value.copy(
                    isRefreshingAddons = false,
                    addons = updated,
                    addonHealthMap = health.associateBy { it.id },
                    allCatalogs = browseable,
                    statusMessage = "Refreshed ${updated.size} addons directly from device.",
                    isStatusError = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRefreshingAddons = false,
                    statusMessage = ApiErrorParser.format(e, "Addon refresh failed"),
                    isStatusError = true,
                )
            }
        }
    }

    // ─── Providers & Resources (Unified Toggle + Bulk ON/OFF) ───
    fun onProviderSearchChanged(q: String) {
        _uiState.value = _uiState.value.copy(providerSearch = q)
    }

    fun setProviderFilter(filter: String) {
        _uiState.value = _uiState.value.copy(providerFilter = filter)
    }

    fun toggleProviderResource(item: ProviderResourceItem) {
        repository.toggleProviderResource(item)
        refreshProviderSnapshot()
    }

    fun turnOnAllShownProviders() {
        val shown = _uiState.value.filteredProviders
        repository.setProviderResourcesBatch(shown, enabled = true)
        refreshProviderSnapshot("Turned ON ${shown.size} shown sources.")
    }

    fun turnOffAllShownProviders() {
        val shown = _uiState.value.filteredProviders
        repository.setProviderResourcesBatch(shown, enabled = false)
        refreshProviderSnapshot("Turned OFF ${shown.size} shown sources.")
    }

    private fun refreshProviderSnapshot(message: String? = null) {
        viewModelScope.launch {
            val (providers, browseable) = coroutineScope {
                val p = async {
                    runCatching { repository.fetchUnifiedProviderResources() }
                        .getOrDefault(_uiState.value.providerResources)
                }
                val c = async {
                    runCatching { repository.fetchAllCatalogDefinitions() }
                        .getOrDefault(_uiState.value.allCatalogs)
                        .filterNot { it.isSearchRequired }
                        .distinctBy { it.catalogKey }
                }
                p.await() to c.await()
            }
            val effectiveKeys = if (PrefsStore.hasSavedHomeSections()) {
                PrefsStore.getEnabledHomeSections().toSet()
            } else {
                browseable.filterNot { isAdultCatalogDef(it) }.take(12).map { it.catalogKey }.toSet()
            }
            _uiState.value = _uiState.value.copy(
                addons = repository.fetchAddons(),
                csRepos = repository.fetchCloudStreamRepos().repos,
                providerResources = providers,
                allCatalogs = browseable,
                enabledSectionKeys = effectiveKeys,
                statusMessage = message,
                isStatusError = false,
            )
        }
    }

    // ─── Live TV & IPTV Management ───
    fun refreshIptvChannels() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRefreshingIptv = true)
            try {
                val res = withContext(Dispatchers.IO) { repository.refreshIptvChannels() }
                _uiState.value = _uiState.value.copy(
                    isRefreshingIptv = false,
                    iptvPlaylists = res.playlists,
                    iptvChannelCount = res.count,
                    statusMessage = "Refreshed ${res.count} Live TV channels.",
                    isStatusError = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRefreshingIptv = false,
                    statusMessage = ApiErrorParser.format(e, "IPTV refresh failed"),
                    isStatusError = true,
                )
            }
        }
    }

    fun addIptvPlaylist(request: AddIptvPlaylistRequest) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true, statusMessage = null, isStatusError = false)
            try {
                val (pls, ch) = withContext(Dispatchers.IO) {
                    val updated = repository.addIptvPlaylist(request)
                    val channels = repository.fetchIptvChannels()
                    updated to channels
                }
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    iptvPlaylists = pls,
                    iptvChannelCount = ch.total,
                    statusMessage = "Loaded playlist \"${request.name}\" (${ch.total} channels active).",
                    isStatusError = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    statusMessage = ApiErrorParser.format(e, "Failed to add playlist"),
                    isStatusError = true,
                )
            }
        }
    }

    fun toggleIptvPlaylist(id: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val pls = repository.toggleIptvPlaylist(id)
                    val ch = repository.fetchIptvChannels()
                    pls to ch.total
                }
            }.onSuccess { (pls, total) ->
                _uiState.value = _uiState.value.copy(iptvPlaylists = pls, iptvChannelCount = total)
            }
        }
    }

    fun toggleIptvPlaylistAdult(id: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val pls = repository.toggleIptvPlaylistAdult(id)
                    val ch = repository.fetchIptvChannels()
                    pls to ch.total
                }
            }.onSuccess { (pls, total) ->
                _uiState.value = _uiState.value.copy(iptvPlaylists = pls, iptvChannelCount = total)
            }
        }
    }

    fun removeIptvPlaylist(id: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val pls = repository.removeIptvPlaylist(id)
                    val ch = repository.fetchIptvChannels()
                    pls to ch.total
                }
            }.onSuccess { (pls, total) ->
                _uiState.value = _uiState.value.copy(
                    iptvPlaylists = pls,
                    iptvChannelCount = total,
                    statusMessage = "IPTV playlist removed.",
                    isStatusError = false,
                )
            }
        }
    }

    fun restoreDefaultIptvPlaylists() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRefreshingIptv = true, statusMessage = null, isStatusError = false)
            runCatching {
                withContext(Dispatchers.IO) {
                    val pls = repository.restoreDefaultIptvPlaylists()
                    val ch = repository.fetchIptvChannels()
                    pls to ch.total
                }
            }.onSuccess { (pls, total) ->
                _uiState.value = _uiState.value.copy(
                    isRefreshingIptv = false,
                    iptvPlaylists = pls,
                    iptvChannelCount = total,
                    statusMessage = "Default IPTV playlists restored.",
                    isStatusError = false,
                )
            }.onFailure { e ->
                _uiState.value = _uiState.value.copy(
                    isRefreshingIptv = false,
                    statusMessage = ApiErrorParser.format(e, "Restore defaults failed"),
                    isStatusError = true,
                )
            }
        }
    }

    fun retryIptvPlaylist(id: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRefreshingIptv = true)
            runCatching {
                withContext(Dispatchers.IO) {
                    val pls = repository.retryIptvPlaylist(id)
                    val ch = repository.fetchIptvChannels()
                    pls to ch.total
                }
            }.onSuccess { (pls, total) ->
                _uiState.value = _uiState.value.copy(
                    isRefreshingIptv = false,
                    iptvPlaylists = pls,
                    iptvChannelCount = total,
                )
            }.onFailure { e ->
                _uiState.value = _uiState.value.copy(
                    isRefreshingIptv = false,
                    statusMessage = ApiErrorParser.format(e, "Playlist retry failed"),
                    isStatusError = true,
                )
            }
        }
    }

    // ─── CloudStream + FTP + Emby Management ───
    fun toggleCloudStreamMaster() {
        val res = repository.toggleCloudStreamMaster()
        _uiState.value = _uiState.value.copy(
            csMasterEnabled = res.masterEnabled ?: !_uiState.value.csMasterEnabled,
        )
        refreshProviderSnapshot()
    }

    fun addCloudStreamRepo(url: String) {
        val clean = url.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true, statusMessage = null, isStatusError = false)
            try {
                val res = repository.addCloudStreamRepo(clean)
                val (providers, browseable) = coroutineScope {
                    val p = async { repository.fetchUnifiedProviderResources() }
                    val c = async {
                        runCatching { repository.fetchAllCatalogDefinitions() }
                            .getOrDefault(_uiState.value.allCatalogs)
                            .filterNot { it.isSearchRequired }
                            .distinctBy { it.catalogKey }
                    }
                    p.await() to c.await()
                }
                val effectiveKeys = if (PrefsStore.hasSavedHomeSections()) {
                    PrefsStore.getEnabledHomeSections().toSet()
                } else {
                    browseable.filterNot { isAdultCatalogDef(it) }.take(12).map { it.catalogKey }.toSet()
                }
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    csRepos = res.repos ?: repository.fetchCloudStreamRepos().repos,
                    providerResources = providers,
                    allCatalogs = browseable,
                    enabledSectionKeys = effectiveKeys,
                    statusMessage = "Added CloudStream Repo: ${res.repo?.name ?: "Repository"}",
                    isStatusError = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    statusMessage = ApiErrorParser.format(e, "Add CloudStream repo failed"),
                    isStatusError = true,
                )
            }
        }
    }

    fun toggleCloudStreamRepo(repoId: String) {
        repository.toggleCloudStreamRepo(repoId).repos?.let {
            _uiState.value = _uiState.value.copy(csRepos = it)
        }
        refreshProviderSnapshot()
    }

    fun removeCloudStreamRepo(repoId: String) {
        val res = repository.removeCloudStreamRepo(repoId)
        _uiState.value = _uiState.value.copy(csRepos = res.repos ?: emptyList())
        refreshProviderSnapshot("Repository removed.")
    }

    fun toggleExpandedRepo(repoId: String) {
        _uiState.value = _uiState.value.copy(
            expandedRepoId = if (_uiState.value.expandedRepoId == repoId) null else repoId
        )
    }

    fun onCsPluginSearchChanged(q: String) {
        _uiState.value = _uiState.value.copy(csPluginSearch = q)
    }

    fun toggleCloudStreamPlugin(repoId: String, pluginKey: String) {
        repository.toggleCloudStreamPlugin(repoId, pluginKey).repos?.let {
            _uiState.value = _uiState.value.copy(csRepos = it)
        }
        refreshProviderSnapshot()
    }

    fun enableAllCloudStreamPlugins(repoId: String) {
        repository.enableAllCloudStreamPlugins(repoId).repos?.let {
            _uiState.value = _uiState.value.copy(csRepos = it)
        }
        refreshProviderSnapshot()
    }

    fun disableAllCloudStreamPlugins(repoId: String) {
        repository.disableAllCloudStreamPlugins(repoId).repos?.let {
            _uiState.value = _uiState.value.copy(csRepos = it)
        }
        refreshProviderSnapshot()
    }

    fun setAllCloudStreamPluginsGlobally(enabled: Boolean) {
        repository.setAllCloudStreamPluginsGlobally(enabled).repos?.let {
            _uiState.value = _uiState.value.copy(csRepos = it)
        }
        refreshProviderSnapshot(if (enabled) "All CloudStream extensions enabled." else "All CloudStream extensions disabled.")
    }

    fun installOrUnloadCs3Plugin(plugin: CloudStreamPlugin) {
        val key = plugin.pluginKey
        if (_uiState.value.loadedCs3Keys.contains(key)) {
            repository.unloadCs3Plugin(key)
            _uiState.value = _uiState.value.copy(
                loadedCs3Keys = repository.getLoadedCs3Keys(),
                statusMessage = "Unloaded .cs3 extension: ${plugin.name}",
                isStatusError = false,
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loadingCs3Key = key, statusMessage = null, isStatusError = false)
            val info = repository.loadCs3Plugin(plugin)
            _uiState.value = _uiState.value.copy(
                loadingCs3Key = null,
                loadedCs3Keys = repository.getLoadedCs3Keys(),
                statusMessage = if (info.error == null) {
                    "Loaded .cs3 via DexClassLoader: ${info.name} (${info.apiCount} providers)"
                } else {
                    "${info.name}: ${info.error}"
                },
                isStatusError = info.error != null,
            )
        }
    }

    fun addFtpServer(url: String) {
        if (url.isBlank()) return
        _uiState.value = _uiState.value.copy(
            ftpServers = repository.addFtpServer(url),
            statusMessage = "Custom FTP server added locally.",
            isStatusError = false,
        )
    }

    fun removeFtpServer(url: String) {
        _uiState.value = _uiState.value.copy(
            ftpServers = repository.removeFtpServer(url),
            statusMessage = "FTP server removed.",
            isStatusError = false,
        )
    }

    fun addEmbyServer(name: String, serverUrl: String, apiKey: String, username: String, password: String) {
        if (serverUrl.isBlank()) return
        _uiState.value = _uiState.value.copy(
            embyServers = repository.addEmbyServer(name, serverUrl, apiKey, username, password),
            statusMessage = "Emby server saved locally.",
            isStatusError = false,
        )
    }

    fun toggleEmbyServer(id: String) {
        _uiState.value = _uiState.value.copy(embyServers = repository.toggleEmbyServer(id))
    }

    fun removeEmbyServer(id: String) {
        _uiState.value = _uiState.value.copy(
            embyServers = repository.removeEmbyServer(id),
            statusMessage = "Emby server removed.",
            isStatusError = false,
        )
    }

    // ─── TMDB Configuration ───
    fun onTmdbKeyChanged(value: String) {
        _uiState.value = _uiState.value.copy(tmdbKeyInput = value, tmdbMessage = null, isTmdbError = false)
    }

    fun saveAndVerifyTmdbKey() {
        val key = _uiState.value.tmdbKeyInput.trim()
        if (key.isBlank()) {
            PrefsStore.setTmdbApiKey("")
            _uiState.value = _uiState.value.copy(
                savedTmdbKey = "",
                tmdbKeyInput = "",
                tmdbMessage = "TMDB key cleared. App runs independently on addons.",
                isTmdbError = false,
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSavingTmdb = true, tmdbMessage = null, isTmdbError = false)
            try {
                val res = repository.saveConfig(tmdbApiKey = key)
                _uiState.value = _uiState.value.copy(
                    isSavingTmdb = false,
                    savedTmdbKey = res.config?.tmdbApiKey ?: key,
                    tmdbMessage = if (res.success) "TMDB API Key verified & saved locally!" else (res.error ?: "Invalid key."),
                    isTmdbError = !res.success,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSavingTmdb = false,
                    tmdbMessage = ApiErrorParser.format(e, "TMDB verification failed"),
                    isTmdbError = true,
                )
            }
        }
    }

    // ─── Home Catalog Grouped Accordions (NO 16-item cap!) ───
    fun onSectionSearchChanged(query: String) {
        _uiState.value = _uiState.value.copy(sectionSearch = query)
    }

    fun setCatalogSourceFilter(filter: String) {
        _uiState.value = _uiState.value.copy(catalogSourceFilter = filter)
    }

    fun toggleCatalogGroupExpanded(groupName: String) {
        val current = _uiState.value.expandedCatalogGroups.toMutableSet()
        if (!current.add(groupName)) current.remove(groupName)
        _uiState.value = _uiState.value.copy(expandedCatalogGroups = current)
    }

    fun expandAllCatalogGroups() {
        val allGroups = _uiState.value.allCatalogs.map { catalogGroupName(it) }.toSet()
        _uiState.value = _uiState.value.copy(expandedCatalogGroups = allGroups)
    }

    fun collapseAllCatalogGroups() {
        _uiState.value = _uiState.value.copy(expandedCatalogGroups = emptySet())
    }

    fun toggleCatalogGroupSelection(groupName: String) {
        val groupKeys = _uiState.value.allCatalogs
            .filter { catalogGroupName(it) == groupName }
            .map { it.catalogKey }
        val updated = _uiState.value.enabledSectionKeys.toMutableSet()
        val allActive = groupKeys.isNotEmpty() && groupKeys.all { updated.contains(it) }
        if (allActive) {
            updated.removeAll(groupKeys.toSet())
        } else {
            updated.addAll(groupKeys)
        }
        persistSections(updated)
    }

    fun toggleCatalogSection(key: String) {
        val currentList = PrefsStore.getEnabledHomeSections().toMutableList()
        if (currentList.contains(key)) {
            currentList.remove(key)
        } else {
            currentList.add(key)
        }
        persistSections(currentList.toSet(), currentList)
    }

    fun moveHomeSectionUp(key: String) {
        val currentList = PrefsStore.getEnabledHomeSections().toMutableList()
        val idx = currentList.indexOf(key)
        if (idx > 0) {
            val item = currentList.removeAt(idx)
            currentList.add(idx - 1, item)
            persistSections(currentList.toSet(), currentList)
        }
    }

    fun moveHomeSectionDown(key: String) {
        val currentList = PrefsStore.getEnabledHomeSections().toMutableList()
        val idx = currentList.indexOf(key)
        if (idx >= 0 && idx < currentList.size - 1) {
            val item = currentList.removeAt(idx)
            currentList.add(idx + 1, item)
            persistSections(currentList.toSet(), currentList)
        }
    }

    fun resetDefaultSections() {
        val defaults = _uiState.value.allCatalogs
            .filterNot { isAdultCatalogDef(it) }
            .take(12)
            .map { it.catalogKey }
        persistSections(defaults.toSet(), defaults)
    }

    fun disableAllSections() {
        persistSections(emptySet(), emptyList())
    }

    private fun persistSections(keys: Set<String>, orderedList: List<String>? = null) {
        val list = orderedList ?: keys.toList()
        PrefsStore.setEnabledHomeSections(list)
        _uiState.value = _uiState.value.copy(
            enabledSectionKeys = keys,
            catalogMessage = "Home sections updated (${keys.size} active).",
        )
    }

    fun setPreferredQuality(q: String) = PrefsStore.setPreferredQuality(q)
    fun setPreferredAudio(a: String) = PrefsStore.setPreferredAudio(a)
    fun setPlaybackMode(mode: String) = PrefsStore.setPlaybackMode(mode)
    fun clearWatchlist() = PrefsStore.clearWatchlist()
    fun clearContinueWatching() = PrefsStore.clearWatchProgress()

    fun refreshApiCacheStats() {
        viewModelScope.launch {
            val stats = withContext(Dispatchers.IO) {
                runCatching { HttpCacheRepository.getStatsSnapshot() }
                    .getOrDefault(HttpCacheEngine.CacheStatsSnapshot())
            }
            _cacheStats.value = stats
            _uiState.value = _uiState.value.copy(
                apiCacheEntryCount = stats.totalEntries,
                apiCacheBytes = stats.totalBytes,
            )
        }
    }

    fun clearApiCache() {
        viewModelScope.launch {
            val refreshed = withContext(Dispatchers.IO) {
                HttpCacheRepository.clearAll()
                PersistentApiCache.clearAll()
                StremioAddonManager.invalidateManifestCache(null)
                HttpCacheRepository.getStatsSnapshot()
            }
            _cacheStats.value = refreshed
            _uiState.value = _uiState.value.copy(
                apiCacheEntryCount = refreshed.totalEntries,
                apiCacheBytes = refreshed.totalBytes,
                statusMessage = "Cleared persistent HTTP cache, API & addon data.",
                isStatusError = false,
            )
        }
    }

    fun setCacheMaxSizeMb(mb: Int) = PrefsStore.setCacheMaxSizeMb(mb)
    fun setCacheCatalogMinutes(minutes: Int) = PrefsStore.setCacheCatalogMinutes(minutes)
    fun setCacheMetaHours(hours: Int) = PrefsStore.setCacheMetaHours(hours)
    fun setCacheStreamsMinutes(minutes: Int) = PrefsStore.setCacheStreamsMinutes(minutes)
    fun setCacheSubtitlesHours(hours: Int) = PrefsStore.setCacheSubtitlesHours(hours)
    fun setCacheCreditsHours(hours: Int) = PrefsStore.setCacheCreditsHours(hours)
    fun setCacheTrailerHours(hours: Int) = PrefsStore.setCacheTrailerHours(hours)
    fun setPrefetchWifiOnly(enabled: Boolean) = PrefsStore.setPrefetchWifiOnly(enabled)
    fun setPrefetchStreamsOnSeason(enabled: Boolean) = PrefsStore.setPrefetchStreamsOnSeason(enabled)
    fun resetCacheDefaults() = PrefsStore.resetCacheDefaults()

    // Download engine setters
    fun setDownloadQuality(q: String) = PrefsStore.setDownloadQuality(q)
    fun setDownloadAudio(a: String) = PrefsStore.setDownloadAudio(a)
    fun setDownloadConnections(conns: Int) = PrefsStore.setDownloadConnections(conns)
    fun setDownloadSimultaneous(count: Int) = PrefsStore.setDownloadSimultaneous(count)
    fun setDownloadSpeedLimitKbps(kbps: Long) = PrefsStore.setDownloadSpeedLimitKbps(kbps)
    fun setDownloadWifiOnly(wifiOnly: Boolean) = PrefsStore.setDownloadWifiOnly(wifiOnly)
    fun setDownloadAllowMobile(allow: Boolean) = PrefsStore.setDownloadAllowMobile(allow)
    fun setDownloadMultiNetworkBoost(enabled: Boolean) = PrefsStore.setDownloadMultiNetworkBoost(enabled)
    fun setDownloadUseLegacyEngine(useLegacy: Boolean) = PrefsStore.setDownloadUseLegacyEngine(useLegacy)
    fun setDownloadRetryCount(retries: Int) = PrefsStore.setDownloadRetryCount(retries)
    fun setDownloadStallTimeout(sec: Int) = PrefsStore.setDownloadStallTimeout(sec)
    fun setDownloadStorageLocation(path: String) = PrefsStore.setDownloadStorageLocation(path)
    fun addDownloadWifiOnlyHost(hostOrUrl: String) = PrefsStore.setHostWifiOnly(hostOrUrl, true)
    fun removeDownloadWifiOnlyHost(hostOrUrl: String) = PrefsStore.setHostWifiOnly(hostOrUrl, false)
    fun setDownloadEngine(engine: String) = PrefsStore.setDownloadEngine(engine)
    fun setDownloadTestUrl(url: String) = PrefsStore.setDownloadTestUrl(url)

    val saveLocationType: StateFlow<String> = PrefsStore.saveLocationType
    val saveTreeUri: StateFlow<String> = PrefsStore.saveTreeUri
    fun setSaveLocation(type: String, treeUri: String?) = PrefsStore.setSaveLocation(type, treeUri)

    fun runDownloadSelfTest(
        context: Context,
        testUrl: String,
        singleConnection: Boolean = false,
        viaServiceReal: Boolean = false,
    ) {
        if (_isSelfTesting.value) return
        val cleanUrl = testUrl.trim().ifBlank { DownloadSelfTestEngine.DEFAULT_TEST_URL }
        PrefsStore.setDownloadTestUrl(cleanUrl)
        _isSelfTesting.value = true
        _selfTestSteps.value = emptyList()
        _selfTestReport.value = null
        viewModelScope.launch {
            try {
                val report = DownloadSelfTestEngine.runSelfTest(
                    context = context,
                    testUrl = cleanUrl,
                    singleConnectionMode = singleConnection,
                    viaServiceReal = viaServiceReal,
                    engineChoice = PrefsStore.downloadEngine.value,
                    onStepUpdated = { steps -> _selfTestSteps.value = steps },
                )
                _selfTestReport.value = report
                _selfTestSteps.value = report.steps
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    statusMessage = e.localizedMessage ?: "Self-test failed",
                    isStatusError = true,
                )
            } finally {
                _isSelfTesting.value = false
            }
        }
    }

    fun runDownloadEngineCompare(context: Context, testUrl: String) {
        if (_isSelfTesting.value) return
        val cleanUrl = testUrl.trim().ifBlank { DownloadSelfTestEngine.DEFAULT_TEST_URL }
        PrefsStore.setDownloadTestUrl(cleanUrl)
        _isSelfTesting.value = true
        _compareResult.value = null
        _compareStatusText.value = "Starting Kotlin vs Rust benchmark..."
        viewModelScope.launch {
            try {
                val result = DownloadSelfTestEngine.runCompareTest(
                    context = context,
                    testUrl = cleanUrl,
                    onStatus = { msg -> _compareStatusText.value = msg },
                )
                _compareResult.value = result
            } catch (e: Exception) {
                _compareStatusText.value = e.localizedMessage ?: "Compare failed"
            } finally {
                _isSelfTesting.value = false
            }
        }
    }

    fun buildSelfTestClipboardText(): String {
        val parts = mutableListOf<String>()
        _selfTestReport.value?.let { parts.add(it.toClipboardText().trim()) }
        _compareResult.value?.let { parts.add(it.toClipboardText().trim()) }
        if (parts.isEmpty()) {
            val steps = _selfTestSteps.value
            if (steps.isNotEmpty()) {
                val sb = StringBuilder("MMH Download Self-Test (In Progress / Partial)\n")
                steps.forEach { s ->
                    sb.append("${s.stepIndex}. [${s.engine}] ${s.title}: [${s.status}] (${s.elapsedMs}ms) -> ${s.details}\n")
                }
                parts.add(sb.toString().trim())
            } else {
                parts.add("No download self-test or compare report recorded yet.")
            }
        }
        return parts.joinToString("\n\n---\n\n")
    }

    companion object {
        fun catalogGroupName(cat: Catalog): String {
            return cat.groupName?.takeIf { it.isNotBlank() }
                ?: cat.addonName?.takeIf { it.isNotBlank() }
                ?: "Other Sources"
        }

        fun isAdultCatalogDef(cat: Catalog): Boolean = cat.isAdult
    }
}
