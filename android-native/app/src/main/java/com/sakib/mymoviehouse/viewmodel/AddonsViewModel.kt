package com.sakib.mymoviehouse.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sakib.mymoviehouse.data.local.LocalCloudstreamProxy
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.model.AddIptvPlaylistRequest
import com.sakib.mymoviehouse.data.model.AddonHealthItem
import com.sakib.mymoviehouse.data.model.AddonInfo
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.EmbyServerConfig
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.remote.CloudStreamVotingApi
import com.sakib.mymoviehouse.data.repository.HomeRepository
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AddonsTab(val label: String) {
    ADDONS("Stremio & Nuvio"),
    FTP_EMBY("FTP & Emby"),
    CLOUDSTREAM("CloudStream (.cs3)"),
    IPTV("IPTV Playlists"),
}

data class PluginStorageStats(
    val total: Int = 0,
    val downloaded: Int = 0,
    val disabled: Int = 0,
    val notDownloaded: Int = 0,
)

data class AddonsUiState(
    val activeTab: AddonsTab = AddonsTab.ADDONS,
    val isLoading: Boolean = true,
    val isSubmitting: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false,
    // Stremio / Nuvio Addons
    val addons: List<AddonInfo> = emptyList(),
    val healthMap: Map<String, AddonHealthItem> = emptyMap(),
    val isRefreshingHealth: Boolean = false,
    // Custom FTP & Emby
    val ftpServers: List<String> = emptyList(),
    val embyServers: List<EmbyServerConfig> = emptyList(),
    // CloudStream (.cs3 + Local Proxy)
    val csRepos: List<CloudStreamRepo> = emptyList(),
    val csMasterEnabled: Boolean = true,
    val expandedRepoId: String? = null,
    val csPluginSearch: String = "",
    val loadedCs3Keys: Set<String> = emptySet(),
    val loadingCs3Key: String? = null,
    val localProxyUrl: String = LocalCloudstreamProxy.baseUrl,
    val isLocalProxyRunning: Boolean = LocalCloudstreamProxy.isRunning,
    val pluginVotes: Map<String, Int> = emptyMap(),
    val votedUrls: Set<String> = emptySet(),
    val votingUrl: String? = null,
    val outdatedCs3Keys: Set<String> = emptySet(),
    val installedCs3Versions: Map<String, Int> = emptyMap(),
    val pluginStorageStats: PluginStorageStats = PluginStorageStats(),
    val jsDelivrMirrorEnabled: Boolean = false,
    val isBatchCs3Running: Boolean = false,
    // IPTV
    val iptvPlaylists: List<IptvPlaylist> = emptyList(),
)

class AddonsViewModel(private val repository: HomeRepository = HomeRepository()) : ViewModel() {

    private val _uiState = MutableStateFlow(AddonsUiState())
    val uiState: StateFlow<AddonsUiState> = _uiState.asStateFlow()

    init {
        loadAll()
        viewModelScope.launch {
            LocalSourcesStore.addonsFlow
                .drop(1)
                .collect {
                    _uiState.value = _uiState.value.copy(addons = repository.fetchAddons())
                }
        }
    }

    fun selectTab(tab: AddonsTab) {
        _uiState.value = _uiState.value.copy(activeTab = tab, statusMessage = null, isError = false)
    }

    fun clearMessage() {
        _uiState.value = _uiState.value.copy(statusMessage = null, isError = false)
    }

    fun loadAll() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, statusMessage = null, isError = false)
            try {
                val addons = repository.fetchAddons()
                val ftp = repository.fetchFtpServers()
                val emby = repository.fetchEmbyServers()
                val iptv = repository.fetchIptvPlaylists()
                val (health, cs) = coroutineScope {
                    val h = async { runCatching { repository.fetchAddonsHealth() }.getOrDefault(emptyList()) }
                    val c = async { runCatching { repository.fetchCloudStreamRepos() }.getOrNull() }
                    h.await() to c.await()
                }
                val csReposList = cs?.repos ?: emptyList()
                val loadedKeys = repository.getLoadedCs3Keys()
                val installedVersions = repository.getInstalledCs3Versions()
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    addons = addons,
                    healthMap = health.associateBy { it.id },
                    ftpServers = ftp,
                    embyServers = emby,
                    csRepos = csReposList,
                    csMasterEnabled = cs?.masterEnabled ?: true,
                    loadedCs3Keys = loadedKeys,
                    localProxyUrl = LocalCloudstreamProxy.baseUrl,
                    isLocalProxyRunning = LocalCloudstreamProxy.isRunning,
                    pluginVotes = CloudStreamVotingApi.getCachedVotesMap(),
                    votedUrls = repository.getVotedCs3UrlsForRepos(csReposList),
                    outdatedCs3Keys = repository.getOutdatedCs3Keys(csReposList),
                    installedCs3Versions = installedVersions,
                    pluginStorageStats = computePluginStorageStats(csReposList, installedVersions, loadedKeys),
                    jsDelivrMirrorEnabled = repository.isJsDelivrMirrorEnabled(),
                    iptvPlaylists = iptv,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    statusMessage = ApiErrorParser.format(e, "Could not load local sources"),
                    isError = true,
                )
            }
        }
    }

    private fun computePluginStorageStats(
        repos: List<CloudStreamRepo>,
        installedVersions: Map<String, Int>,
        loadedKeys: Set<String>,
    ): PluginStorageStats {
        val uniquePlugins = repos.asSequence()
            .flatMap { it.plugins.asSequence() }
            .distinctBy { it.pluginKey }
            .toList()
        val installedKeys = installedVersions.keys + loadedKeys
        var downloaded = 0
        var disabled = 0
        var notDownloaded = 0
        for (plugin in uniquePlugins) {
            when {
                !plugin.enabled -> disabled++
                plugin.pluginKey in installedKeys -> downloaded++
                else -> notDownloaded++
            }
        }
        return PluginStorageStats(
            total = uniquePlugins.size,
            downloaded = downloaded,
            disabled = disabled,
            notDownloaded = notDownloaded,
        )
    }

    // ─── Stremio Addons Actions ───
    fun addAddon(url: String, name: String? = null) {
        val trimmed = url.trim()
        if (trimmed.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Please enter an addon manifest URL.", isError = true)
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true, statusMessage = null, isError = false)
            try {
                AppLogger.addon("AddonsViewModel.addAddon -> host=${AppLogger.maskUrl(trimmed)}")
                val added = repository.addAddon(trimmed, name)
                val updated = repository.fetchAddons()
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    addons = updated,
                    statusMessage = "Installed addon locally: ${added.name}",
                    isError = false,
                )
            } catch (e: Exception) {
                AppLogger.addonError("AddonsViewModel.addAddon failed: ${e.localizedMessage}", e)
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    statusMessage = ApiErrorParser.format(e, "Failed to install addon"),
                    isError = true,
                )
            }
        }
    }

    fun toggleAddon(id: String) {
        runCatching {
            val toggled = repository.toggleAddon(id)
            AppLogger.addon("AddonsViewModel.toggleAddon -> id=$id enabled=${toggled.enabled}")
            _uiState.value = _uiState.value.copy(addons = repository.fetchAddons())
        }
    }

    fun removeAddon(id: String) {
        runCatching {
            val removed = repository.removeAddon(id)
            AppLogger.addon("AddonsViewModel.removeAddon -> id=$id removed=$removed")
            _uiState.value = _uiState.value.copy(
                addons = repository.fetchAddons(),
                statusMessage = "Addon removed.",
                isError = false,
            )
        }
    }

    fun refreshAddonsAndHealth() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isRefreshingHealth = true)
            try {
                val updated = repository.refreshAddons()
                val health = repository.fetchAddonsHealth(forceRefresh = true)
                _uiState.value = _uiState.value.copy(
                    isRefreshingHealth = false,
                    addons = updated,
                    healthMap = health.associateBy { it.id },
                    statusMessage = "Addons pinged directly from device.",
                    isError = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRefreshingHealth = false,
                    statusMessage = ApiErrorParser.format(e, "Health check failed"),
                    isError = true,
                )
            }
        }
    }

    // ─── Custom FTP & Emby Actions ───
    fun addFtpServer(url: String) {
        val clean = url.trim()
        if (clean.isBlank()) return
        val updated = repository.addFtpServer(clean)
        _uiState.value = _uiState.value.copy(
            ftpServers = updated,
            statusMessage = "Custom FTP server added locally.",
            isError = false,
        )
    }

    fun removeFtpServer(url: String) {
        val updated = repository.removeFtpServer(url)
        _uiState.value = _uiState.value.copy(
            ftpServers = updated,
            statusMessage = "FTP server removed.",
            isError = false,
        )
    }

    fun addEmbyServer(
        name: String,
        serverUrl: String,
        apiKey: String,
        username: String,
        password: String,
    ) {
        if (serverUrl.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Please enter an Emby server URL.", isError = true)
            return
        }
        val updated = repository.addEmbyServer(name, serverUrl, apiKey, username, password)
        _uiState.value = _uiState.value.copy(
            embyServers = updated,
            statusMessage = "Emby server saved locally.",
            isError = false,
        )
    }

    fun toggleEmbyServer(id: String) {
        _uiState.value = _uiState.value.copy(embyServers = repository.toggleEmbyServer(id))
    }

    fun removeEmbyServer(id: String) {
        _uiState.value = _uiState.value.copy(
            embyServers = repository.removeEmbyServer(id),
            statusMessage = "Emby server removed.",
            isError = false,
        )
    }

    // ─── CloudStream Actions ───
    fun toggleCloudStreamMaster() {
        val res = repository.toggleCloudStreamMaster()
        _uiState.value = _uiState.value.copy(
            csMasterEnabled = res.masterEnabled ?: !_uiState.value.csMasterEnabled,
        )
    }

    fun addCloudStreamRepo(url: String, customName: String = "") {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return
        val cleanName = customName.trim()
        val inputWithOptionalName = if (cleanName.isNotBlank() && !trimmed.contains(" : ")) {
            "$cleanName : $trimmed"
        } else {
            trimmed
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true, statusMessage = null, isError = false)
            try {
                val res = repository.addCloudStreamRepo(inputWithOptionalName)
                val updatedRepos = res.repos ?: repository.fetchCloudStreamRepos().repos
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    csRepos = updatedRepos,
                    csMasterEnabled = res.masterEnabled ?: _uiState.value.csMasterEnabled,
                    pluginStorageStats = computePluginStorageStats(
                        updatedRepos,
                        _uiState.value.installedCs3Versions,
                        _uiState.value.loadedCs3Keys,
                    ),
                    statusMessage = "Repository added: ${res.repo?.name ?: "CloudStream Repo"}",
                    isError = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    statusMessage = ApiErrorParser.format(e, "Add repo failed"),
                    isError = true,
                )
            }
        }
    }

    fun toggleCloudStreamRepo(repoId: String) {
        repository.toggleCloudStreamRepo(repoId).repos?.let { updated ->
            _uiState.value = _uiState.value.copy(
                csRepos = updated,
                pluginStorageStats = computePluginStorageStats(
                    updated,
                    _uiState.value.installedCs3Versions,
                    _uiState.value.loadedCs3Keys,
                ),
            )
        }
    }

    fun removeCloudStreamRepo(repoId: String) {
        val res = repository.removeCloudStreamRepo(repoId)
        val updated = res.repos ?: _uiState.value.csRepos.filterNot { it.id == repoId }
        val loadedKeys = repository.getLoadedCs3Keys()
        val installedVersions = repository.getInstalledCs3Versions()
        _uiState.value = _uiState.value.copy(
            csRepos = updated,
            loadedCs3Keys = loadedKeys,
            installedCs3Versions = installedVersions,
            outdatedCs3Keys = repository.getOutdatedCs3Keys(updated),
            pluginStorageStats = computePluginStorageStats(updated, installedVersions, loadedKeys),
            statusMessage = "Repository and exclusive plugins removed.",
            isError = false,
        )
    }

    fun toggleExpandedRepo(repoId: String) {
        val nextExpanded = if (_uiState.value.expandedRepoId == repoId) null else repoId
        _uiState.value = _uiState.value.copy(expandedRepoId = nextExpanded)
        if (nextExpanded != null) {
            val repo = _uiState.value.csRepos.firstOrNull { it.id == nextExpanded } ?: return
            loadVotesForRepo(repo)
        }
    }

    fun onCsPluginSearchChanged(q: String) {
        _uiState.value = _uiState.value.copy(csPluginSearch = q)
    }

    fun toggleCloudStreamPlugin(repoId: String, pluginKey: String) {
        repository.toggleCloudStreamPlugin(repoId, pluginKey).repos?.let { updated ->
            _uiState.value = _uiState.value.copy(
                csRepos = updated,
                pluginStorageStats = computePluginStorageStats(
                    updated,
                    _uiState.value.installedCs3Versions,
                    _uiState.value.loadedCs3Keys,
                ),
            )
        }
    }

    fun enableAllCloudStreamPlugins(repoId: String) {
        repository.enableAllCloudStreamPlugins(repoId).repos?.let { updated ->
            _uiState.value = _uiState.value.copy(
                csRepos = updated,
                pluginStorageStats = computePluginStorageStats(
                    updated,
                    _uiState.value.installedCs3Versions,
                    _uiState.value.loadedCs3Keys,
                ),
            )
        }
    }

    fun disableAllCloudStreamPlugins(repoId: String) {
        repository.disableAllCloudStreamPlugins(repoId).repos?.let { updated ->
            _uiState.value = _uiState.value.copy(
                csRepos = updated,
                pluginStorageStats = computePluginStorageStats(
                    updated,
                    _uiState.value.installedCs3Versions,
                    _uiState.value.loadedCs3Keys,
                ),
            )
        }
    }

    fun refreshCloudStreamRepos() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBatchCs3Running = true, statusMessage = null, isError = false)
            runCatching { repository.refreshCloudStreamRepos() }
                .onSuccess { res ->
                    val installedVersions = repository.getInstalledCs3Versions()
                    _uiState.value = _uiState.value.copy(
                        isBatchCs3Running = false,
                        csRepos = res.repos,
                        outdatedCs3Keys = repository.getOutdatedCs3Keys(res.repos),
                        installedCs3Versions = installedVersions,
                        pluginStorageStats = computePluginStorageStats(
                            res.repos,
                            installedVersions,
                            _uiState.value.loadedCs3Keys,
                        ),
                        votedUrls = repository.getVotedCs3UrlsForRepos(res.repos),
                        statusMessage = "Refreshed ${res.repos.size} CloudStream repositories.",
                        isError = false,
                    )
                }
                .onFailure { e ->
                    _uiState.value = _uiState.value.copy(
                        isBatchCs3Running = false,
                        statusMessage = ApiErrorParser.format(e, "Failed to refresh CloudStream repos"),
                        isError = true,
                    )
                }
        }
    }

    fun toggleJsDelivrMirror() {
        val next = !repository.isJsDelivrMirrorEnabled()
        repository.setJsDelivrMirrorEnabled(next)
        _uiState.value = _uiState.value.copy(
            jsDelivrMirrorEnabled = next,
            statusMessage = if (next) "jsDelivr CDN mirror prioritized for GitHub repos & .cs3 plugins." else "Direct raw.githubusercontent.com downloads enabled (with jsDelivr fallback).",
            isError = false,
        )
    }

    fun installOrUnloadCs3Plugin(plugin: CloudStreamPlugin, forceUpdate: Boolean = false) {
        val key = plugin.pluginKey
        if (!forceUpdate && _uiState.value.loadedCs3Keys.contains(key)) {
            repository.unloadCs3Plugin(key)
            val loadedKeys = repository.getLoadedCs3Keys()
            val installedVersions = repository.getInstalledCs3Versions()
            _uiState.value = _uiState.value.copy(
                loadedCs3Keys = loadedKeys,
                outdatedCs3Keys = repository.getOutdatedCs3Keys(_uiState.value.csRepos),
                installedCs3Versions = installedVersions,
                pluginStorageStats = computePluginStorageStats(
                    _uiState.value.csRepos,
                    installedVersions,
                    loadedKeys,
                ),
                statusMessage = "Unloaded .cs3 extension: ${plugin.name}",
                isError = false,
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                loadingCs3Key = key,
                statusMessage = null,
                isError = false,
            )
            val info = repository.loadCs3Plugin(plugin, forceUpdate = forceUpdate)
            val loadedKeys = repository.getLoadedCs3Keys()
            val installedVersions = repository.getInstalledCs3Versions()
            _uiState.value = _uiState.value.copy(
                loadingCs3Key = null,
                loadedCs3Keys = loadedKeys,
                outdatedCs3Keys = repository.getOutdatedCs3Keys(_uiState.value.csRepos),
                installedCs3Versions = installedVersions,
                pluginStorageStats = computePluginStorageStats(
                    _uiState.value.csRepos,
                    installedVersions,
                    loadedKeys,
                ),
                statusMessage = if (info.error == null) {
                    val verb = if (forceUpdate) "Updated" else "Loaded"
                    "$verb .cs3 v${info.version.coerceAtLeast(1)}: ${info.name} (${info.apiCount} providers)"
                } else {
                    "${info.name}: ${info.error}"
                },
                isError = info.error != null,
            )
        }
    }

    fun updateAllOutdatedCs3() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBatchCs3Running = true, statusMessage = null, isError = false)
            val res = repository.updateAllOutdatedCs3()
            val loadedKeys = repository.getLoadedCs3Keys()
            val installedVersions = repository.getInstalledCs3Versions()
            _uiState.value = _uiState.value.copy(
                isBatchCs3Running = false,
                loadedCs3Keys = loadedKeys,
                outdatedCs3Keys = repository.getOutdatedCs3Keys(_uiState.value.csRepos),
                installedCs3Versions = installedVersions,
                pluginStorageStats = computePluginStorageStats(
                    _uiState.value.csRepos,
                    installedVersions,
                    loadedKeys,
                ),
                statusMessage = when {
                    res.succeeded == 0 && res.failed == 0 -> "All installed .cs3 plugins are already up to date."
                    res.failed == 0 -> "Updated ${res.succeeded} outdated .cs3 plugin(s)."
                    else -> "Updated ${res.succeeded}, failed ${res.failed}: ${res.errors.firstOrNull().orEmpty()}"
                },
                isError = res.failed > 0 && res.succeeded == 0,
            )
        }
    }

    fun downloadMissingCs3InRepo(repoId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBatchCs3Running = true, statusMessage = null, isError = false)
            val res = repository.downloadMissingCs3InRepo(repoId)
            val loadedKeys = repository.getLoadedCs3Keys()
            val installedVersions = repository.getInstalledCs3Versions()
            _uiState.value = _uiState.value.copy(
                isBatchCs3Running = false,
                loadedCs3Keys = loadedKeys,
                outdatedCs3Keys = repository.getOutdatedCs3Keys(_uiState.value.csRepos),
                installedCs3Versions = installedVersions,
                pluginStorageStats = computePluginStorageStats(
                    _uiState.value.csRepos,
                    installedVersions,
                    loadedKeys,
                ),
                statusMessage = when {
                    res.succeeded == 0 && res.failed == 0 -> "No missing enabled .cs3 plugins left in this repository."
                    res.failed == 0 -> "Downloaded & loaded ${res.succeeded} .cs3 extension(s)."
                    else -> "Loaded ${res.succeeded}, ${res.failed} failed (${res.errors.firstOrNull().orEmpty()})"
                },
                isError = res.failed > 0 && res.succeeded == 0,
            )
        }
    }

    fun importLocalCs3(context: Context, uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBatchCs3Running = true, statusMessage = null, isError = false)
            val info = repository.importLocalCs3(context, uri)
            val refreshedRepos = LocalSourcesStore.getCloudStreamRepos()
            val loadedKeys = repository.getLoadedCs3Keys()
            val installedVersions = repository.getInstalledCs3Versions()
            _uiState.value = _uiState.value.copy(
                isBatchCs3Running = false,
                csRepos = refreshedRepos,
                loadedCs3Keys = loadedKeys,
                outdatedCs3Keys = repository.getOutdatedCs3Keys(refreshedRepos),
                installedCs3Versions = installedVersions,
                pluginStorageStats = computePluginStorageStats(
                    refreshedRepos,
                    installedVersions,
                    loadedKeys,
                ),
                statusMessage = if (info.error == null) {
                    "Imported & loaded local .cs3: ${info.name} (${info.apiCount} providers)"
                } else {
                    info.error
                },
                isError = info.error != null,
            )
        }
    }

    fun clearCs3OatCache(context: Context) {
        viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) { repository.clearCs3OatCache(context) }
            _uiState.value = _uiState.value.copy(
                statusMessage = if (cleared > 0) {
                    "Cleared $cleared cached DEX/OAT artifacts. Reload extensions when needed."
                } else {
                    "DEX/OAT cache is already clean."
                },
                isError = false,
            )
        }
    }

    fun loadVotesForRepo(repo: CloudStreamRepo) {
        viewModelScope.launch {
            val votes = runCatching { repository.loadVotesForRepo(repo) }.getOrNull() ?: return@launch
            _uiState.value = _uiState.value.copy(
                pluginVotes = _uiState.value.pluginVotes + votes,
                votedUrls = repository.getVotedCs3UrlsForRepos(_uiState.value.csRepos),
            )
        }
    }

    fun voteForCs3Plugin(plugin: CloudStreamPlugin) {
        val url = plugin.url?.takeIf { it.startsWith("http", ignoreCase = true) }
        if (url == null) {
            _uiState.value = _uiState.value.copy(
                statusMessage = "Only remote repository extensions support community voting.",
                isError = true,
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(votingUrl = url)
            val result = repository.voteForCs3Plugin(plugin)
            _uiState.value = _uiState.value.copy(
                votingUrl = null,
                pluginVotes = _uiState.value.pluginVotes + (url to result.count),
                votedUrls = repository.getVotedCs3UrlsForRepos(_uiState.value.csRepos),
                statusMessage = result.message,
                isError = !result.success,
            )
        }
    }

    // ─── IPTV Playlist Actions ───
    fun addIptvPlaylist(request: AddIptvPlaylistRequest) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true, statusMessage = null, isError = false)
            try {
                val updated = withContext(Dispatchers.IO) { repository.addIptvPlaylist(request) }
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    iptvPlaylists = updated,
                    statusMessage = "Playlist \"${request.name}\" loaded locally!",
                    isError = false,
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isSubmitting = false,
                    statusMessage = ApiErrorParser.format(e, "Failed to add IPTV playlist"),
                    isError = true,
                )
            }
        }
    }

    fun toggleIptvPlaylist(id: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.toggleIptvPlaylist(id) } }
                .onSuccess { updated -> _uiState.value = _uiState.value.copy(iptvPlaylists = updated) }
        }
    }

    fun toggleIptvPlaylistAdult(id: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.toggleIptvPlaylistAdult(id) } }
                .onSuccess { updated -> _uiState.value = _uiState.value.copy(iptvPlaylists = updated) }
        }
    }

    fun removeIptvPlaylist(id: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.removeIptvPlaylist(id) } }
                .onSuccess { updated ->
                    _uiState.value = _uiState.value.copy(
                        iptvPlaylists = updated,
                        statusMessage = "IPTV playlist removed.",
                        isError = false,
                    )
                }
        }
    }

    fun restoreDefaultIptvPlaylists() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true, statusMessage = null, isError = false)
            runCatching { withContext(Dispatchers.IO) { repository.restoreDefaultIptvPlaylists() } }
                .onSuccess { updated ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        iptvPlaylists = updated,
                        statusMessage = "Default IPTV playlists restored.",
                        isError = false,
                    )
                }
                .onFailure { e ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        statusMessage = ApiErrorParser.format(e, "Failed to restore defaults"),
                        isError = true,
                    )
                }
        }
    }

    fun retryIptvPlaylist(id: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSubmitting = true)
            runCatching { withContext(Dispatchers.IO) { repository.retryIptvPlaylist(id) } }
                .onSuccess { updated ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        iptvPlaylists = updated,
                    )
                }
                .onFailure { e ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        statusMessage = ApiErrorParser.format(e, "Retry failed"),
                        isError = true,
                    )
                }
        }
    }
}
