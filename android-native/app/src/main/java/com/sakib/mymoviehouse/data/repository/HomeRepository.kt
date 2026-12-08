package com.sakib.mymoviehouse.data.repository

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.CacheKind
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.model.AddIptvPlaylistRequest
import com.sakib.mymoviehouse.data.model.AddonHealthItem
import com.sakib.mymoviehouse.data.model.AddonInfo
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.AppConfig
import com.sakib.mymoviehouse.data.model.AzNudePageDetail
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CloudStreamActionResponse
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.CloudStreamReposResponse
import com.sakib.mymoviehouse.data.model.EmbyServerConfig
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.HomeResponse
import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.IptvChannelsResponse
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import com.sakib.mymoviehouse.data.model.IptvRefreshResponse
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PersonCreditsResponse
import com.sakib.mymoviehouse.data.model.ProviderResourceItem
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.SaveConfigResponse
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.SubtitleTrack
import com.sakib.mymoviehouse.data.remote.CloudStreamClient
import com.sakib.mymoviehouse.data.remote.CloudstreamPluginLoader
import com.sakib.mymoviehouse.data.remote.DirectSiteScrapers
import com.sakib.mymoviehouse.data.remote.EmbyAndBdixClient
import com.sakib.mymoviehouse.data.remote.FtpDirectoryScanner
import com.sakib.mymoviehouse.data.remote.HttpClients
import com.sakib.mymoviehouse.data.remote.IptvClient
import com.sakib.mymoviehouse.data.remote.LoadedCs3PluginInfo
import com.sakib.mymoviehouse.data.remote.MovieBoxDramachiClient
import com.sakib.mymoviehouse.data.remote.ResolvedTrailer
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.remote.StremioAddonManager
import com.sakib.mymoviehouse.data.remote.TmdbClient
import com.sakib.mymoviehouse.data.remote.YouTubioClient
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 100% standalone on-device repository orchestrating TMDB, Stremio/Nuvio Addons,
 * MovieBox, Dramachi, Custom FTP (Jsoup HTML listings), Emby (X-Emby-Token),
 * BDIX + IBCCT scrapers, CloudStream (.cs3 DexClassLoader + direct site scrapers + 127.0.0.1:8080),
 * and IPTV (M3U URL / Raw / File + Xtream).
 */
open class HomeRepository {

    private val tmdbClient = TmdbClient()
    private val ftpScanner = FtpDirectoryScanner()
    private val embyAndBdixClient = EmbyAndBdixClient()
    private val iptvClient = IptvClient()
    private val cloudStreamClient = CloudStreamClient()

    // ─── Local Config & TMDB Verification ───
    fun fetchConfig(): AppConfig {
        return AppConfig(
            tmdbApiKey = PrefsStore.getTmdbApiKey(),
            addons = fetchAddons(),
            homeCatalogSections = PrefsStore.getEnabledHomeSections(),
        )
    }

    suspend fun saveConfig(
        tmdbApiKey: String? = null,
        homeCatalogSections: List<String>? = null,
    ): SaveConfigResponse {
        if (tmdbApiKey != null) {
            val trimmed = tmdbApiKey.trim()
            if (trimmed.isEmpty()) {
                PrefsStore.setTmdbApiKey("")
            } else {
                val valid = tmdbClient.validateKey(trimmed)
                if (!valid) {
                    return SaveConfigResponse(
                        success = false,
                        config = fetchConfig(),
                        error = "Invalid TMDB v3 API Key.",
                    )
                }
                PrefsStore.setTmdbApiKey(trimmed)
            }
            HttpCacheRepository.invalidateKind(CacheKind.CATALOG)
        }
        if (homeCatalogSections != null) {
            PrefsStore.setEnabledHomeSections(homeCatalogSections)
        }
        return SaveConfigResponse(success = true, config = fetchConfig())
    }

    suspend fun validateTmdbKey(key: String): Boolean = tmdbClient.validateKey(key)

    data class HomeSnapshotCache(
        val homeRows: List<Catalog> = emptyList(),
        val catalogDefs: List<Catalog> = emptyList(),
        val iptvCount: Int = 0,
    )

    suspend fun getCachedHomeSnapshot(allowStale: Boolean = true): HttpCacheEngine.FetchResult<HomeSnapshotCache>? {
        val sig = LocalSourcesStore.computeSourcesSignature()
        return HttpCacheRepository.getCachedTyped<HomeSnapshotCache>(
            key = "home_snapshot|$sig",
            kind = CacheKind.CATALOG,
            allowStale = allowStale,
            allowExpiredOffline = true,
            addonId = "home",
        )?.takeIf { it.value.homeRows.isNotEmpty() || it.value.catalogDefs.isNotEmpty() }
    }

    suspend fun saveHomeSnapshot(homeRows: List<Catalog>, catalogDefs: List<Catalog>, iptvCount: Int) {
        if (homeRows.isEmpty() && catalogDefs.isEmpty()) return
        val sig = LocalSourcesStore.computeSourcesSignature()
        HttpCacheRepository.putCachedObject(
            key = "home_snapshot|$sig",
            kind = CacheKind.CATALOG,
            value = HomeSnapshotCache(homeRows = homeRows, catalogDefs = catalogDefs, iptvCount = iptvCount),
            ttl = HttpCacheEngine.FetchTtl(
                freshMs = PrefsStore.getCatalogFreshTtlMs(),
                staleMs = PrefsStore.getCatalogStaleTtlMs(),
            ),
            addonId = "home",
        )
    }

    // ─── Home, Catalogs & Streaming Platforms ───
    suspend fun fetchHome(): HomeResponse {
        val rows = fetchCatalogRows()
        return HomeResponse(catalogs = rows, rows = rows)
    }

    suspend fun fetchCatalogRows(forceRefresh: Boolean = false): List<Catalog> = coroutineScope {
        val enabledSections = PrefsStore.getEnabledHomeSections()
        if (enabledSections.isEmpty()) {
            return@coroutineScope runCatching {
                com.sakib.mymoviehouse.data.remote.AddonPlatformCatalogProvider
                    .fetchTrendingCatalogsForHero(forceRefresh = forceRefresh)
            }.getOrDefault(emptyList())
        }

        val wantedAddons = enabledSections.map { it.substringBefore(':') }.filter { it.isNotBlank() }.toSet()
        val stremioJob = async {
            val allAddons = LocalSourcesStore.getAddons().filter {
                it.enabled && (wantedAddons.isEmpty() || it.id in wantedAddons)
            }
            if (allAddons.isEmpty()) emptyList()
            else runCatching { StremioAddonManager.fetchAddonHomeCatalogsForAddons(allAddons, forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
                .filter { it.safeItems.isNotEmpty() }
        }
        val customCsJob = async {
            if (!LocalSourcesStore.isCloudStreamMasterEnabled()) return@async emptyList()
            val repos = runCatching { fetchCloudStreamRepos().repos }.getOrDefault(emptyList())
            val userRepoDefs = repos.filter { it.enabled && !it.builtin }
                .flatMap { buildCatalogDefsForRepo(it) }
                .filterNot { it.isAdult }
                .take(8)
            userRepoDefs.map { def ->
                async {
                    val items = runCatching {
                        fetchCatalogItems(def.addonId.orEmpty(), def.type, def.id, forceRefresh = forceRefresh)
                    }.getOrDefault(emptyList())
                    def.copy(items = items)
                }
            }.awaitAll().filter { it.safeItems.isNotEmpty() }
        }
        val primaryRows = (stremioJob.await() + customCsJob.await()).distinctBy { it.catalogKey }
        if (primaryRows.any { row -> row.safeItems.any { !it.bestBackdrop.isNullOrBlank() } }) {
            primaryRows
        } else {
            val fallbackHeroRows = runCatching {
                com.sakib.mymoviehouse.data.remote.AddonPlatformCatalogProvider.fetchTrendingCatalogsForHero(forceRefresh = forceRefresh)
            }.getOrDefault(emptyList())
            (primaryRows + fallbackHeroRows).distinctBy { it.catalogKey }
        }
    }

    suspend fun fetchAllCatalogDefinitions(forceRefresh: Boolean = false): List<Catalog> = coroutineScope {
        val stremioJob = async {
            runCatching { StremioAddonManager.fetchCatalogDefinitions(forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
        }
        val csJob = async {
            runCatching { fetchCloudStreamCatalogDefinitions() }.getOrDefault(emptyList())
        }
        (stremioJob.await() + csJob.await()).distinctBy { it.catalogKey }
    }

    suspend fun fetchCloudStreamCatalogDefinitions(): List<Catalog> = coroutineScope {
        if (!LocalSourcesStore.isCloudStreamMasterEnabled()) return@coroutineScope emptyList()
        val repos = runCatching { fetchCloudStreamRepos().repos }.getOrDefault(emptyList())
        val repoDefs = repos.filter { it.enabled }
            .flatMap { buildCatalogDefsForRepo(it) }

        val adultReposEnabled = repos.any {
            it.enabled && (
                it.id.contains("cxxx", true) ||
                    it.id.contains("gizlikeyif", true) ||
                    it.plugins.any { p -> p.enabled && p.tvTypes.any { t -> t.equals("NSFW", true) } }
                )
        } || LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_ADULT_SCRAPERS)

        val builtInAdultDefs = if (adultReposEnabled) listOf(
            Catalog(
                addonId = "cloudstream-film1k",
                addonName = "[CloudStream] Film1K",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "Film1K",
                sourceType = "cloudstream",
                id = "cs_film1k",
                type = "movie",
                name = "Film1K (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-aznude",
                addonName = "[CloudStream] AzNude",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "AzNude",
                sourceType = "cloudstream",
                id = "cs_aznude",
                type = "movie",
                name = "AzNude (18+)",
                genres = listOf("Adult"),
            ),
        ) else emptyList()

        val combined = (builtInAdultDefs + repoDefs).distinctBy { it.catalogKey }
        if (adultReposEnabled) {
            com.sakib.mymoviehouse.data.remote.AdultPlatformCatalogHelper.ensureNamedAdultPlatformCatalogs(combined)
        } else {
            combined
        }
    }

    private fun buildCatalogDefsForRepo(repo: CloudStreamRepo): List<Catalog> {
        val csCatalogDefs = mutableListOf<Catalog>()
        val lowerRepo = repo.name.lowercase()
        val groupLabel = "[CloudStream] ${repo.name}"
        for (plugin in repo.plugins.filter { it.enabled }) {
            val pName = plugin.name
            val lowerName = pName.lowercase()
            val isAdult = com.sakib.mymoviehouse.data.remote.AdultPlatformCatalogHelper.isNsfwOrAdultPlugin(plugin, repo.name)

            val supportsTv = plugin.tvTypes.any {
                it.equals("TvSeries", true) || it.equals("Anime", true) || it.equals("AsianDrama", true)
            }
            val supportsMovie = plugin.tvTypes.isEmpty() || plugin.tvTypes.any {
                it.equals("Movie", true) || it.equals("AnimeMovie", true) || it.equals("NSFW", true)
            } || !supportsTv

            val genres = if (isAdult) listOf("Adult") else emptyList()
            val addonId = "cloudstream-${plugin.pluginKey}"

            if (supportsMovie) {
                csCatalogDefs.add(
                    Catalog(
                        addonId = addonId,
                        addonName = "[CloudStream] $pName",
                        groupName = groupLabel,
                        repoName = repo.name,
                        pluginName = pName,
                        sourceType = "cloudstream",
                        id = "cs_${plugin.pluginKey}",
                        type = "movie",
                        name = if (isAdult) "$pName (18+)" else "$pName • Movies",
                        genres = genres,
                    )
                )
            }
            if (supportsTv) {
                csCatalogDefs.add(
                    Catalog(
                        addonId = addonId,
                        addonName = "[CloudStream] $pName",
                        groupName = groupLabel,
                        repoName = repo.name,
                        pluginName = pName,
                        sourceType = "cloudstream",
                        id = "cs_${plugin.pluginKey}_series",
                        type = "series",
                        name = "$pName • Series",
                        genres = genres,
                    )
                )
            }
        }
        return csCatalogDefs
    }

    suspend fun fetchCatalogItems(
        addonId: String,
        type: String,
        catalogId: String,
        extra: Map<String, String> = emptyMap(),
        forceRefresh: Boolean = false,
    ): List<Meta> {
        val page = extra["page"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        if (addonId == "tmdb-native" || catalogId.startsWith("tmdb_")) {
            return if (PrefsStore.getTmdbApiKey().isNotBlank()) {
                tmdbClient.fetchCatalogById(catalogId, page = page)
            } else emptyList()
        }
        if (addonId.startsWith("cloudstream-", ignoreCase = true) || catalogId.startsWith("cs_")) {
            val extraKey = extra.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
            val csCacheKey = "cs_catalog|$addonId|$type|$catalogId|$extraKey"
            val ttl = HttpCacheEngine.FetchTtl(
                freshMs = PrefsStore.getCatalogFreshTtlMs(),
                staleMs = PrefsStore.getCatalogStaleTtlMs(),
            )
            val res = HttpCacheRepository.cachedFetchTyped<List<Meta>>(
                key = csCacheKey,
                kind = CacheKind.CATALOG,
                ttl = ttl,
                addonId = addonId,
                forceRefresh = forceRefresh,
                fetcher = { _ ->
                    val targetKey = addonId.removePrefix("cloudstream-").ifBlank {
                        catalogId.removePrefix("cs_").removeSuffix("_series")
                    }
                    val repos = LocalSourcesStore.getCloudStreamRepos()
                    var matchedRepoName = "CloudStream"
                    var matchedPlugin: CloudStreamPlugin? = null
                    for (r in repos) {
                        val found = r.plugins.firstOrNull {
                            it.pluginKey.equals(targetKey, true) || it.name.equals(targetKey, true)
                        }
                        if (found != null) {
                            matchedRepoName = r.name
                            matchedPlugin = found
                            break
                        }
                    }
                    val plugin = matchedPlugin ?: CloudStreamPlugin(
                        internalName = targetKey,
                        name = targetKey,
                        tvTypes = if (targetKey.contains("film1k", true) || targetKey.contains("aznude", true)) listOf("NSFW") else listOf("Movie"),
                    )
                    val scraped = DirectSiteScrapers.fetchCloudStreamPluginCatalog(
                        plugin = plugin,
                        repoName = matchedRepoName,
                        type = type,
                        page = page,
                        extra = extra,
                        tmdbClient = tmdbClient,
                    )
                    HttpCacheEngine.RawFetchPayload(
                        body = HttpClients.gson.toJson(scraped),
                        isEmptyPayload = scraped.isEmpty(),
                    )
                },
            )
            return res?.value.orEmpty()
        }
        return StremioAddonManager.fetchCatalog(addonId, type, catalogId, extra, forceRefresh = forceRefresh)
    }

    suspend fun fetchPlatformContent(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
    ): List<Meta> {
        if (PrefsStore.getTmdbApiKey().isNotBlank()) {
            val tmdbItems = runCatching {
                tmdbClient.fetchPlatformContent(
                    platformName = platformName,
                    category = category,
                    platformId = platformId,
                )
            }.getOrDefault(emptyList())
            if (tmdbItems.isNotEmpty()) return tmdbItems
        }
        val defs = getPlatformCategoryDefs(platformName, category, platformId)
        val firstDef = defs.firstOrNull() ?: return emptyList()
        if (com.sakib.mymoviehouse.data.remote.AdultPlatformCatalogHelper.isAdultPlatformRequest(platformName, category, platformId)) {
            return defs.take(2).flatMap { def ->
                runCatching {
                    com.sakib.mymoviehouse.data.remote.AddonPlatformCatalogProvider
                        .fetchSinglePlatformCategoryRow(platformName, category, platformId, def, tmdbClient)
                        .safeItems
                }.getOrDefault(emptyList())
            }.distinctBy { it.imdbId ?: it.id.ifBlank { "${it.type}:${it.displayTitle}" } }
        }
        return com.sakib.mymoviehouse.data.remote.AddonPlatformCatalogProvider
            .fetchSinglePlatformCategoryRow(platformName, category, platformId, firstDef, tmdbClient)
            .safeItems
    }

    fun getPlatformCategoryDefs(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
    ): List<TmdbClient.PlatformCategoryDef> =
        tmdbClient.getPlatformCategoryDefs(platformName, category, platformId)

    suspend fun fetchPlatformCategoryRow(
        platformName: String,
        category: String?,
        platformId: String?,
        def: TmdbClient.PlatformCategoryDef,
        forceRefresh: Boolean = false,
    ): Catalog = com.sakib.mymoviehouse.data.remote.AddonPlatformCatalogProvider.fetchSinglePlatformCategoryRow(
        platformName = platformName,
        category = category,
        platformId = platformId,
        def = def,
        tmdbClient = tmdbClient,
        forceRefresh = forceRefresh,
    )

    suspend fun fetchPlatformCategoriesProgressive(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
        forceRefresh: Boolean = false,
        maxConcurrency: Int = 3,
        onCategoryUpdate: (categoryId: String, result: Result<Catalog>) -> Unit,
    ) {
        com.sakib.mymoviehouse.data.remote.AddonPlatformCatalogProvider.fetchPlatformCategoriesProgressive(
            platformName = platformName,
            category = category,
            platformId = platformId,
            tmdbClient = tmdbClient,
            forceRefresh = forceRefresh,
            maxConcurrency = maxConcurrency,
            onCategoryUpdate = onCategoryUpdate,
        )
    }

    suspend fun getLocalSearchCandidates(query: String): List<Meta> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return emptyList()
        val snap = runCatching { getCachedHomeSnapshot(allowStale = true)?.value }.getOrNull() ?: return emptyList()
        return snap.homeRows
            .flatMap { it.safeItems }
            .filter { it.displayTitle.lowercase().contains(q) }
            .distinctBy { it.imdbId ?: it.id.ifBlank { "${it.type}:${it.displayTitle}" } }
            .take(8)
    }

    // ─── Search, Meta, Episodes, Credits, Similar ───
    suspend fun search(query: String): List<Meta> = coroutineScope {
        val q = query.trim()
        if (q.isBlank()) return@coroutineScope emptyList()
        val searchKey = "search|${q.lowercase()}|${LocalSourcesStore.computeSourcesSignature()}"
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        try {
            val cached = HttpCacheRepository.cachedFetchTyped<List<Meta>>(
                key = searchKey,
                kind = CacheKind.CATALOG,
                ttl = ttl,
                addonId = "search",
                fetcher = { _ ->
                    val addonSearchDef = async {
                        try {
                            StremioAddonManager.searchEnabledAddons(q)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    val cinemetaDef = async {
                        try {
                            StremioAddonManager.searchCinemeta(q)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    val tmdbDef = async {
                        if (PrefsStore.getTmdbApiKey().isNotBlank()) {
                            try {
                                tmdbClient.search(q)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else emptyList()
                    }
                    val mbDef = async {
                        if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX)) {
                            try {
                                MovieBoxDramachiClient.searchMovieBox(q)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else emptyList()
                    }
                    val drDef = async {
                        if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_DRAMACHI)) {
                            try {
                                MovieBoxDramachiClient.searchDramachi(q)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else emptyList()
                    }
                    val csSearchDef = async {
                        if (LocalSourcesStore.isCloudStreamMasterEnabled()) {
                            try {
                                val rawRepos = LocalSourcesStore.getCloudStreamRepos()
                                val hydratedRepos = if (rawRepos.any { it.enabled && it.plugins.isEmpty() }) {
                                    withTimeoutOrNull(4_500L) {
                                        cloudStreamClient.hydrateReposIfNeeded(rawRepos)
                                    } ?: rawRepos
                                } else rawRepos
                                val prioritized = LocalSourcesStore.prioritizeRepos(hydratedRepos)
                                CloudstreamPluginLoader.ensureEnabledPluginsLoaded(prioritized, titleHint = q)
                                CloudstreamPluginLoader.searchPluginsAsMeta(q)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else emptyList()
                    }
                    val ytSearchDef = async {
                        val ytEnabled = LocalSourcesStore.getAddons().any {
                            (it.id.equals("youtubio", true) || it.manifestUrl.contains("youtubio", true)) && it.enabled
                        }
                        if (ytEnabled) {
                            try {
                                YouTubioClient.searchVideos(q)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                emptyList()
                            }
                        } else emptyList()
                    }
                    val addonsRes = addonSearchDef.await()
                    val csRes = csSearchDef.await()
                    val ytRes = ytSearchDef.await()
                    val cinemetaRes = if (addonsRes.size + csRes.size < 8) cinemetaDef.await() else emptyList()
                    val combined = (addonsRes + csRes + ytRes + cinemetaRes + tmdbDef.await() + mbDef.await() + drDef.await())
                        .distinctBy { it.imdbId ?: it.id.ifBlank { "${it.type}:${it.displayTitle}" } }
                    HttpCacheEngine.RawFetchPayload(
                        body = HttpClients.gson.toJson(combined),
                        isEmptyPayload = combined.isEmpty(),
                    )
                },
            )
            cached?.value.orEmpty()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }
    }

    open suspend fun fetchMeta(type: String, id: String): Meta =
        fetchMetaProgressive(type = type, id = id, forceRefresh = false, onPartial = {})

    /**
     * Progressive meta resolution backed by Room `http_cache` (`META` 12h fresh / 30d stale).
     * Emits the first useful partial response immediately via [onPartial] and upgrades as slower
     * addons + TMDB complete, caching the merged result per series/movie ID.
     */
    open suspend fun fetchMetaProgressive(
        type: String,
        id: String,
        forceRefresh: Boolean = false,
        onPartial: suspend (Meta) -> Unit,
    ): Meta {
        val metaCacheKey = "merged_meta|$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
        val metaTtl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val cached = if (!forceRefresh) {
            HttpCacheRepository.getCachedTyped<Meta>(
                key = metaCacheKey,
                kind = CacheKind.META,
                allowStale = true,
                allowExpiredOffline = true,
                addonId = "merged-meta",
            )
        } else null

        if (cached != null) {
            val cachedNorm = normalizeMetaSeasons(cached.value)
            onPartial(cachedNorm)
            if (!cached.isStale) {
                return cachedNorm
            }
        }

        if (DirectSiteScrapers.isCustomScrapedId(id)) {
            val direct = runCatching { DirectSiteScrapers.getCustomMeta(id) }.getOrNull()
            if (direct != null) {
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, direct, metaTtl, addonId = "cs-direct")
                onPartial(direct)
                return direct
            }
            if (cached != null) return normalizeMetaSeasons(cached.value)
        }
        if (id.startsWith("mb:")) {
            val mb = runCatching { MovieBoxDramachiClient.getMovieBoxMeta(id) }.getOrNull()
            if (mb != null) {
                val norm = normalizeMetaSeasons(mb)
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, norm, metaTtl, addonId = "moviebox")
                onPartial(norm)
                return norm
            }
            if (cached != null) return normalizeMetaSeasons(cached.value)
        }
        if (id.startsWith("dr:")) {
            val dr = runCatching { MovieBoxDramachiClient.getDramachiMeta(id) }.getOrNull()
            if (dr != null) {
                val norm = normalizeMetaSeasons(dr)
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, norm, metaTtl, addonId = "dramachi")
                onPartial(norm)
                return norm
            }
            if (cached != null) return normalizeMetaSeasons(cached.value)
        }
        if (CloudstreamPluginLoader.isCs3Id(id)) {
            if (CloudstreamPluginLoader.getLoadedPluginKeys().isEmpty() && LocalSourcesStore.isCloudStreamMasterEnabled()) {
                val rawRepos = LocalSourcesStore.getCloudStreamRepos()
                val hydratedRepos = if (rawRepos.any { it.enabled && it.plugins.isEmpty() }) {
                    withTimeoutOrNull(4_500L) { cloudStreamClient.hydrateReposIfNeeded(rawRepos) } ?: rawRepos
                } else rawRepos
                CloudstreamPluginLoader.ensureEnabledPluginsLoaded(LocalSourcesStore.prioritizeRepos(hydratedRepos))
            }
            val csMeta = runCatching { CloudstreamPluginLoader.fetchMetaForCs3Id(id) }.getOrNull()
            if (csMeta != null) {
                val norm = normalizeMetaSeasons(csMeta)
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, norm, metaTtl, addonId = "cs3-dex")
                onPartial(norm)
                return norm
            }
            if (cached != null) return normalizeMetaSeasons(cached.value)
        }
        if (id.startsWith("yt_id:", ignoreCase = true)) {
            val ytMeta = runCatching { YouTubioClient.fetchMeta(id) }.getOrNull()
            if (ytMeta != null) {
                val norm = normalizeMetaSeasons(ytMeta)
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, norm, metaTtl, addonId = "youtubio")
                onPartial(norm)
                return norm
            }
            if (cached != null) return normalizeMetaSeasons(cached.value)
        }

        val mergeMutex = Mutex()
        var latestAdMeta: Meta? = null
        var latestTmdbMeta: Meta? = null
        var lastEmittedMeta: Meta? = cached?.let { normalizeMetaSeasons(it.value) }

        suspend fun emitCombinedIfReady() {
            val snapshot = mergeMutex.withLock {
                val combined = combineAddonAndTmdbMeta(latestAdMeta, latestTmdbMeta) ?: return@withLock null
                val norm = normalizeMetaSeasons(combined)
                lastEmittedMeta = norm
                norm
            }
            if (snapshot != null) {
                onPartial(snapshot)
            }
        }

        var merged = coroutineScope {
            val addonJob = launch {
                runCatching {
                    StremioAddonManager.fetchMetaProgressive(type, id, forceRefresh = forceRefresh) { partialAd ->
                        mergeMutex.withLock { latestAdMeta = partialAd }
                        emitCombinedIfReady()
                    }
                }.getOrNull()?.let { finalAd ->
                    mergeMutex.withLock { latestAdMeta = finalAd }
                    emitCombinedIfReady()
                }
            }
            val tmdbJob = launch {
                if (PrefsStore.getTmdbApiKey().isNotBlank()) {
                    val tmdbRes = runCatching { tmdbClient.fetchMeta(type, id, forceRefresh = forceRefresh) }.getOrNull()
                    if (tmdbRes != null) {
                        mergeMutex.withLock { latestTmdbMeta = tmdbRes }
                        emitCombinedIfReady()
                    }
                }
            }
            addonJob.join()
            tmdbJob.join()
            mergeMutex.withLock { combineAddonAndTmdbMeta(latestAdMeta, latestTmdbMeta) }
        }

        val currentMerged = merged
        if (currentMerged != null) {
            val isSeries = currentMerged.type.equals("series", ignoreCase = true) || currentMerged.type.equals("tv", ignoreCase = true)
            val distinctSeasonsCount = currentMerged.safeVideos.mapNotNull { it.season }.filter { it > 0 }.distinct().size
            val imdbCandidate = currentMerged.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
            if (isSeries && distinctSeasonsCount <= 1 && imdbCandidate != null && !imdbCandidate.equals(id.substringBefore(":"), ignoreCase = true)) {
                val imdbAddonMeta = runCatching { StremioAddonManager.fetchMetaFromAddons("series", imdbCandidate) }.getOrNull()
                if (imdbAddonMeta != null) {
                    merged = mergeTwoMetas(currentMerged, imdbAddonMeta)
                }
            }
        }

        val resolved = merged?.let { normalizeMetaSeasons(it) }
        if (resolved != null) {
            HttpCacheRepository.putCachedObject(
                key = metaCacheKey,
                kind = CacheKind.META,
                value = resolved,
                ttl = metaTtl,
                addonId = "merged-meta",
            )
            onPartial(resolved)
            return resolved
        }

        // Offline/failure fallback if an expired cached copy exists
        if (cached != null) {
            AppLogger.cacheWarn("META offline/stale fallback id=$id")
            return normalizeMetaSeasons(cached.value)
        }
        lastEmittedMeta?.let { return it }

        throw IllegalStateException("Metadata not found for \"$id\".")
    }

    open suspend fun prefetchMeta(type: String, id: String) {
        if (id.isBlank() || DirectSiteScrapers.isCustomScrapedId(id) || CloudstreamPluginLoader.isCs3Id(id)) return
        val metaCacheKey = "merged_meta|$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
        val freshExisting = HttpCacheRepository.getCachedTyped<Meta>(
            key = metaCacheKey,
            kind = CacheKind.META,
            allowStale = false,
            allowExpiredOffline = false,
            addonId = "merged-meta",
        )
        if (freshExisting != null) return
        runCatching {
            fetchMetaProgressive(type = type, id = id, forceRefresh = false, onPartial = {})
        }
    }

    private fun combineAddonAndTmdbMeta(adMeta: Meta?, tmdbMeta: Meta?): Meta? = when {
        adMeta != null && tmdbMeta != null -> mergeTwoMetas(adMeta, tmdbMeta)
        adMeta != null -> adMeta
        else -> tmdbMeta
    }

    private fun mergeTwoMetas(primary: Meta, secondary: Meta): Meta {
        val primaryVideos = if (primary.safeVideos.size >= secondary.safeVideos.size) primary.safeVideos else secondary.safeVideos
        val secondaryVideos = if (primary.safeVideos.size >= secondary.safeVideos.size) secondary.safeVideos else primary.safeVideos
        return primary.copy(
            tmdbId = primary.tmdbId ?: secondary.tmdbId,
            imdbId = primary.imdbId?.takeIf { it.isNotBlank() } ?: secondary.imdbId,
            poster = primary.poster?.takeIf { it.isNotBlank() } ?: secondary.poster,
            background = primary.background?.takeIf { it.isNotBlank() } ?: secondary.background,
            description = primary.description?.takeIf { it.isNotBlank() } ?: secondary.description,
            cast = primary.safeCast.ifEmpty { secondary.safeCast },
            genres = primary.safeGenres.ifEmpty { secondary.safeGenres },
            director = primary.safeDirector.ifEmpty { secondary.safeDirector },
            seasons = (primary.safeSeasons + secondary.safeSeasons)
                .sortedByDescending { it.episodeCount }
                .distinctBy { it.seasonNumber }
                .sortedWith(compareBy<Season> { if (it.seasonNumber > 0) 0 else 1 }.thenBy { it.seasonNumber }),
            videos = (primaryVideos + secondaryVideos)
                .sortedByDescending {
                    (if (!it.title.isNullOrBlank() || !it.name.isNullOrBlank()) 2 else 0) +
                        (if (!it.thumbnail.isNullOrBlank()) 1 else 0)
                }
                .distinctBy { "${it.season ?: 1}:${it.episode ?: it.number ?: 0}" }
                .sortedWith(compareBy<com.sakib.mymoviehouse.data.model.Video> { it.season ?: 1 }.thenBy { it.episode ?: it.number ?: 0 }),
            trailers = (primary.safeTrailers + secondary.safeTrailers)
                .distinctBy { it.source?.trim().orEmpty() }
                .filter { !it.source.isNullOrBlank() },
        )
    }

    private fun normalizeMetaSeasons(meta: Meta): Meta = normalizeMetaSeasonsModel(meta)

    open suspend fun fetchSimilar(type: String, id: String): List<Meta> {
        if (DirectSiteScrapers.isCustomScrapedId(id) || CloudstreamPluginLoader.isCs3Id(id) ||
            id.startsWith("yt_id:", true) || id.startsWith("mb:") || id.startsWith("dr:") ||
            PrefsStore.getTmdbApiKey().isBlank()
        ) {
            return emptyList()
        }
        return tmdbClient.fetchSimilar(type, id)
    }

    open suspend fun fetchTmdbTrailerFallback(
        type: String,
        id: String,
        title: String?,
        year: String?,
    ): ResolvedTrailer? {
        if (DirectSiteScrapers.isCustomScrapedId(id) || CloudstreamPluginLoader.isCs3Id(id) ||
            id.startsWith("yt_id:", true) || PrefsStore.getTmdbApiKey().isBlank()
        ) {
            return null
        }
        return tmdbClient.fetchTrailerYouTubeKey(type, id, title, year)
    }

    open suspend fun fetchAzNudeDetail(id: String): AzNudePageDetail? =
        DirectSiteScrapers.scrapeAzNudeDetail(id)

    open suspend fun resolveAzNudeClipStreams(clipPageUrl: String): List<Stream> =
        DirectSiteScrapers.getCustomStreams(DirectSiteScrapers.encodeAzNudeId(clipPageUrl))
            .filter { StreamUrlResolver.isValidPlayableStream(it) }

    open suspend fun fetchPersonCredits(nameOrId: String): PersonCreditsResponse =
        if (PrefsStore.getTmdbApiKey().isNotBlank()) tmdbClient.fetchPersonCredits(nameOrId)
        else PersonCreditsResponse()

    open suspend fun fetchSeasonEpisodes(id: String, seasonNumber: Int, imdbId: String? = null): List<Episode> {
        val epCacheKey = "episodes|$id|$seasonNumber|${imdbId.orEmpty()}|${LocalSourcesStore.computeSourcesSignature()}"
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<Episode>>(
            key = epCacheKey,
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "episodes",
            fetcher = { _ ->
                val resolved = fetchSeasonEpisodesFromSources(id, seasonNumber, imdbId)
                    ?: return@cachedFetchTyped null
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(resolved),
                    isEmptyPayload = resolved.isEmpty(),
                )
            },
        )
        return cached?.value.orEmpty()
    }

    private suspend fun fetchSeasonEpisodesFromSources(
        id: String,
        seasonNumber: Int,
        imdbId: String?,
    ): List<Episode>? = coroutineScope {
        val baseId = when {
            id.startsWith("tt", ignoreCase = true) -> id.substringBefore(":")
            id.count { it == ':' } >= 2 -> id.split(":").take(2).joinToString(":")
            else -> id
        }
        if (id.startsWith("mb:") || id.startsWith("dr:") || CloudstreamPluginLoader.isCs3Id(id)) {
            val m = runCatching { fetchMeta("series", id) }.getOrNull()
            if (m != null && m.safeVideos.isNotEmpty()) {
                val mbEps = m.safeVideos.filter { (it.season ?: 1) == seasonNumber }.map { v ->
                    val epNum = v.number ?: v.episode ?: 1
                    Episode(
                        id = v.id ?: "$baseId:$seasonNumber:$epNum",
                        episodeNumber = epNum,
                        seasonNumber = v.season ?: seasonNumber,
                        name = v.title ?: v.name ?: "Episode $epNum",
                        overview = v.overview ?: "",
                        stillPath = v.thumbnail ?: m.poster,
                        airDate = v.released?.take(10) ?: "",
                    )
                }.distinctBy { it.episodeNumber }.sortedBy { it.episodeNumber }
                if (mbEps.isNotEmpty()) return@coroutineScope mbEps
            }
        }

        val candidateIds = buildList {
            add(baseId)
            val cleanImdb = imdbId?.substringBefore(":")?.trim()
            if (!cleanImdb.isNullOrBlank() && !cleanImdb.equals(baseId, ignoreCase = true)) {
                add(cleanImdb)
            }
        }

        // Parallelize Stremio addons + Cinemeta + TMDB season lookup across candidate IDs
        val addonTasks = candidateIds.map { candidate ->
            async {
                val addonMeta = runCatching { StremioAddonManager.fetchMetaFromAddons("series", candidate) }.getOrNull()
                if (addonMeta != null && addonMeta.safeVideos.isNotEmpty()) {
                    val validIds = (candidateIds + listOfNotNull(addonMeta.id.substringBefore(":"), addonMeta.imdbId))
                        .filter { it.isNotBlank() }
                    addonMeta.safeVideos
                        .filter { (it.season ?: 1) == seasonNumber }
                        .filter { videoBelongsToSeries(it.id, validIds) }
                        .mapIndexed { idx, v ->
                            val epNum = v.episode ?: v.number ?: (idx + 1)
                            Episode(
                                id = v.id ?: "$candidate:$seasonNumber:$epNum",
                                episodeNumber = epNum,
                                seasonNumber = v.season ?: seasonNumber,
                                name = v.title ?: v.name ?: "Episode $epNum",
                                overview = v.overview ?: "",
                                stillPath = v.thumbnail ?: addonMeta.poster,
                                airDate = v.released?.take(10) ?: "",
                            )
                        }
                        .distinctBy { it.episodeNumber }
                        .sortedBy { it.episodeNumber }
                } else emptyList()
            }
        }
        val tmdbTasks = if (PrefsStore.getTmdbApiKey().isNotBlank()) {
            candidateIds.map { candidate ->
                async {
                    runCatching { tmdbClient.fetchSeasonEpisodes("series", candidate, seasonNumber) }
                        .getOrDefault(emptyList())
                }
            }
        } else emptyList()

        val allAddonEps = addonTasks.awaitAll().firstOrNull { it.isNotEmpty() }
        if (allAddonEps != null) return@coroutineScope allAddonEps
        val allTmdbEps = tmdbTasks.awaitAll().firstOrNull { it.isNotEmpty() }
        if (allTmdbEps != null) return@coroutineScope allTmdbEps
        emptyList()
    }

    open suspend fun fetchSubtitles(
        type: String,
        id: String,
        meta: Meta? = null,
    ): List<SubtitleTrack> {
        if (!LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX) && !id.startsWith("mb:")) {
            return emptyList()
        }
        val isSeries = type.equals("series", true) || type.equals("tv", true)
        val (_, season, episode) = extractSeriesTarget(id, isSeries)
        val title = meta?.displayTitle?.takeIf { it != "Untitled" } ?: return emptyList()
        val year = meta.displayYear.takeIf { it.length >= 4 }
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getSubtitlesFreshTtlMs(),
            staleMs = PrefsStore.getSubtitlesStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<SubtitleTrack>>(
            key = "subtitles|$type|$id",
            kind = CacheKind.SUBTITLES,
            ttl = ttl,
            addonId = "moviebox-subs",
            fetcher = { _ ->
                val subs = runCatching {
                    MovieBoxDramachiClient.getMovieBoxSubtitles(
                        title = title,
                        year = year,
                        type = if (isSeries) "series" else "movie",
                        season = season,
                        episode = episode,
                        explicitId = id.takeIf { it.startsWith("mb:") },
                    )
                }.getOrNull() ?: return@cachedFetchTyped null
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(subs),
                    isEmptyPayload = subs.isEmpty(),
                )
            },
        )
        return cached?.value.orEmpty()
    }

    open suspend fun fetchStreams(type: String, id: String, meta: Meta? = null): List<Stream> =
        fetchStreamsStreaming(type, id, meta, onStreamsBatch = null, onAddonStatus = {})

    /**
     * Fetches and merges streams directly on-device with live per-addon status updates.
     * Each addon/provider caches its own stream list separately under `CacheKind.STREAMS`
     * so fast addons appear immediately while slow addons remain in `"loading"` state.
     */
    open suspend fun fetchStreamsStreaming(
        type: String,
        id: String,
        meta: Meta? = null,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
        onAddonStatus: suspend (AddonScanStatus) -> Unit,
    ): List<Stream> = fetchStreamsStreamingInternal(
        type = type,
        id = id,
        meta = meta,
        forceRefresh = false,
        isPrefetch = false,
        onStreamsBatch = onStreamsBatch,
        onAddonStatus = onAddonStatus,
    )

    open suspend fun refreshStreamsStreaming(
        type: String,
        id: String,
        meta: Meta? = null,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
        onAddonStatus: suspend (AddonScanStatus) -> Unit,
    ): List<Stream> = fetchStreamsStreamingInternal(
        type = type,
        id = id,
        meta = meta,
        forceRefresh = true,
        isPrefetch = false,
        onStreamsBatch = onStreamsBatch,
        onAddonStatus = onAddonStatus,
    )

    open suspend fun prefetchStreams(type: String, id: String, meta: Meta? = null) {
        if (id.isBlank()) return
        runCatching {
            fetchStreamsStreamingInternal(
                type = type,
                id = id,
                meta = meta,
                forceRefresh = false,
                isPrefetch = true,
                onStreamsBatch = null,
                onAddonStatus = {},
            )
        }
    }

    private suspend fun fetchStreamsStreamingInternal(
        type: String,
        id: String,
        meta: Meta? = null,
        forceRefresh: Boolean = false,
        isPrefetch: Boolean = false,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
        onAddonStatus: suspend (AddonScanStatus) -> Unit,
    ): List<Stream> = coroutineScope {
        if (DirectSiteScrapers.isCustomScrapedId(id)) {
            val t0 = System.currentTimeMillis()
            val providerTitle = if (id.startsWith("cs:film1k:", ignoreCase = true)) "Film1K" else "Direct Site Extractor"
            onAddonStatus(AddonScanStatus(id = "cs-direct", name = providerTitle, status = "loading"))
            val ttl = HttpCacheEngine.FetchTtl(
                freshMs = PrefsStore.getStreamsFreshTtlMs(),
                staleMs = PrefsStore.getStreamsStaleTtlMs(),
            )
            var outcomeErr: String? = null
            val cached = HttpCacheRepository.cachedFetchTyped<List<Stream>>(
                key = "streams|cs-direct|$id",
                kind = CacheKind.STREAMS,
                ttl = ttl,
                addonId = "cs-direct",
                forceRefresh = forceRefresh,
                alwaysRevalidateOnHit = !forceRefresh && !isPrefetch,
                onRefreshed = { fresh ->
                    val cleaned = fresh.filter { StreamUrlResolver.isInspectableStream(it) }
                        .map { it.copy(fromStaleCache = false) }
                    if (cleaned.isNotEmpty()) {
                        onStreamsBatch?.invoke(cleaned)
                        onAddonStatus(
                            AddonScanStatus(
                                id = "cs-direct",
                                name = providerTitle,
                                status = "ok",
                                count = cleaned.size,
                                latencyMs = System.currentTimeMillis() - t0,
                            )
                        )
                    }
                },
                fetcher = { _ ->
                    val outcome = try {
                        DirectSiteScrapers.getCustomStreamsDetailed(id)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DirectSiteScrapers.CustomStreamsResult(
                            streams = emptyList(),
                            errorReason = e.localizedMessage ?: "No playable source found on the page",
                        )
                    }
                    outcomeErr = outcome.errorReason
                    val inspectable = outcome.streams.filter { StreamUrlResolver.isInspectableStream(it) }
                    if (inspectable.isEmpty() && !outcome.errorReason.isNullOrBlank()) {
                        null
                    } else {
                        HttpCacheEngine.RawFetchPayload(
                            body = HttpClients.gson.toJson(inspectable),
                            isEmptyPayload = inspectable.isEmpty(),
                        )
                    }
                },
            )
            val inspectable = cached?.value.orEmpty()
                .filter { StreamUrlResolver.isInspectableStream(it) }
                .map { it.copy(fromStaleCache = cached?.isStale == true) }
            AppLogger.streams("source=$providerTitle count=${inspectable.size} error='${outcomeErr.orEmpty()}' (${System.currentTimeMillis() - t0}ms)")
            onAddonStatus(
                AddonScanStatus(
                    id = "cs-direct",
                    name = providerTitle,
                    status = if (inspectable.isNotEmpty()) "ok" else "error",
                    count = inspectable.size,
                    latencyMs = System.currentTimeMillis() - t0,
                    error = if (inspectable.isNotEmpty()) null else (outcomeErr ?: "No playable source found on the page"),
                )
            )
            if (inspectable.isNotEmpty()) {
                onStreamsBatch?.invoke(inspectable)
            }
            return@coroutineScope inspectable
        }

        if (CloudstreamPluginLoader.isCs3Id(id)) {
            return@coroutineScope fetchCachedSourceStreams(
                id = "cs3-dex",
                name = "CloudStream (.cs3)",
                cacheKey = "streams|cs3-id|$id",
                forceRefresh = forceRefresh,
                isPrefetch = isPrefetch,
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                if (CloudstreamPluginLoader.getLoadedPluginKeys().isEmpty() && LocalSourcesStore.isCloudStreamMasterEnabled()) {
                    val rawRepos = LocalSourcesStore.getCloudStreamRepos()
                    val hydratedRepos = if (rawRepos.any { it.enabled && it.plugins.isEmpty() }) {
                        withTimeoutOrNull(4_500L) { cloudStreamClient.hydrateReposIfNeeded(rawRepos) } ?: rawRepos
                    } else rawRepos
                    CloudstreamPluginLoader.ensureEnabledPluginsLoaded(LocalSourcesStore.prioritizeRepos(hydratedRepos))
                }
                CloudstreamPluginLoader.fetchStreamsForCs3Id(id)
            }
        }

        val isSeries = type.equals("series", true) || type.equals("tv", true)
        val (baseId, season, episode) = extractSeriesTarget(id, isSeries)

        val resolvedMeta = meta ?: runCatching { fetchMeta(type, baseId) }.getOrNull()
        val imdbBase = resolvedMeta?.imdbId?.takeIf { it.startsWith("tt") }
            ?: baseId.takeIf { it.startsWith("tt") }
        val isExplicitMetaVideoId = resolvedMeta?.safeVideos?.any { !it.id.isNullOrBlank() && it.id == id } == true
        val stremioTargetId = when {
            isSeries && isExplicitMetaVideoId -> id
            isSeries && id.startsWith("tt", ignoreCase = true) && id.count { it == ':' } >= 2 -> id
            imdbBase != null && isSeries -> "$imdbBase:${season.coerceAtLeast(0)}:${episode.coerceAtLeast(1)}"
            imdbBase != null -> imdbBase
            else -> id
        }

        val ftpServers = LocalSourcesStore.getFtpServers()
        val embyServers = if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_EMBY_SERVERS)) {
            LocalSourcesStore.getEmbyServers()
        } else emptyList()
        val useBdix = LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_BDIX_FTP)
        val useCustomFtp = LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_CUSTOM_FTP)
        val useMovieBox = LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX) || id.startsWith("mb:")
        val useDramachi = LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_DRAMACHI) || id.startsWith("dr:")

        val title = resolvedMeta?.displayTitle?.takeIf { it != "Untitled" }
        val year = resolvedMeta?.displayYear?.takeIf { it.length >= 4 }

        val stremioDeferred = async {
            runCatching {
                StremioAddonManager.fetchRawStreamsWithStatus(
                    type = type,
                    streamId = stremioTargetId,
                    onStatus = onAddonStatus,
                    onStreamsBatch = onStreamsBatch,
                    forceRefresh = forceRefresh,
                    isPrefetch = isPrefetch,
                )
            }.getOrDefault(emptyList())
        }

        val movieBoxDeferred = async {
            if (!useMovieBox || title.isNullOrBlank()) emptyList()
            else fetchCachedSourceStreams(
                id = "moviebox-tui",
                name = "MovieBox Sources",
                cacheKey = "streams|moviebox-tui|$type|$stremioTargetId",
                forceRefresh = forceRefresh,
                isPrefetch = isPrefetch,
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                MovieBoxDramachiClient.getMovieBoxStreams(
                    title = title,
                    year = year,
                    type = if (isSeries) "series" else "movie",
                    season = season,
                    episode = episode,
                    explicitId = id.takeIf { it.startsWith("mb:") },
                )
            }
        }

        val dramachiDeferred = async {
            if (!useDramachi || title.isNullOrBlank()) emptyList()
            else fetchCachedSourceStreams(
                id = "dramachi",
                name = "Dramachi",
                cacheKey = "streams|dramachi|$type|$stremioTargetId",
                forceRefresh = forceRefresh,
                isPrefetch = isPrefetch,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                MovieBoxDramachiClient.getDramachiStreams(
                    title = title,
                    type = if (isSeries) "series" else "movie",
                    season = season,
                    episode = episode,
                    explicitId = id.takeIf { it.startsWith("dr:") },
                )
            }
        }

        val ftpDeferred = async {
            if (!useCustomFtp || title.isNullOrBlank() || ftpServers.isEmpty()) emptyList()
            else fetchWithTimeoutStatus(
                id = "custom-ftp",
                name = "Custom FTP Servers",
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                ftpScanner.searchServersForTitle(
                    servers = ftpServers,
                    title = title,
                    year = year,
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                ).map { p ->
                    Stream(
                        url = p.url,
                        rawUrl = p.url,
                        name = "[CustomFTP] ${p.serverLabel}",
                        title = p.detailsLine,
                        quality = p.qualityBadge,
                        size = p.sizeBadge,
                        sound = p.audioBadge,
                        addonId = "custom-ftp",
                        addonName = "Custom FTP Servers",
                        serverName = p.serverLabel,
                        behaviorHints = BehaviorHints(
                            notWebReady = p.preferLibVlc,
                            proxyHeaders = if (p.headers.isNotEmpty()) ProxyHeaders(p.headers) else null,
                        ),
                    )
                }
            }
        }

        val embyBdixDeferred = async {
            if (title.isNullOrBlank() || (!useBdix && embyServers.isEmpty())) emptyList()
            // Authenticated Emby responses carry X-Emby-Token and are never persisted into shared http_cache
            else fetchWithTimeoutStatus(
                id = "bdix-emby",
                name = "Emby & BDIX FTP",
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                if (useBdix) {
                    embyAndBdixClient.searchEmbyAndBdix(
                        embyServers = embyServers,
                        title = title,
                        imdbId = imdbBase,
                        year = year,
                        isSeries = isSeries,
                        season = season.coerceAtLeast(1),
                        episode = episode.coerceAtLeast(1),
                    )
                } else {
                    embyAndBdixClient.searchEmbyAndBdix(
                        embyServers = embyServers,
                        title = title,
                        imdbId = imdbBase,
                        year = year,
                        isSeries = isSeries,
                        season = season.coerceAtLeast(1),
                        episode = episode.coerceAtLeast(1),
                    ).filter { StreamUrlResolver.isEmbySource(it) }
                }
            }
        }

        val cs3Deferred = async {
            val csEnabled = LocalSourcesStore.isCloudStreamMasterEnabled()
            val repos = if (csEnabled) LocalSourcesStore.getCloudStreamRepos() else emptyList()
            val hasLoadedPlugins = CloudstreamPluginLoader.getLoadedPluginKeys().isNotEmpty()
            val hasEligibleRepos = repos.any { r ->
                r.enabled && (r.plugins.isEmpty() || r.plugins.any { p -> p.enabled })
            }
            if (title.isNullOrBlank() || !csEnabled || (!hasEligibleRepos && !hasLoadedPlugins)) {
                emptyList()
            } else fetchCachedSourceStreams(
                id = "cs3-dex",
                name = "CloudStream (.cs3)",
                cacheKey = "streams|cs3-dex|$type|$stremioTargetId",
                forceRefresh = forceRefresh,
                isPrefetch = isPrefetch,
                timeoutMs = 18_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                val hydratedRepos = if (repos.any { it.enabled && it.plugins.isEmpty() }) {
                    withTimeoutOrNull(4_500L) { cloudStreamClient.hydrateReposIfNeeded(repos) } ?: repos
                } else repos
                val prioritizedRepos = LocalSourcesStore.prioritizeRepos(hydratedRepos)
                CloudstreamPluginLoader.ensureEnabledPluginsLoaded(prioritizedRepos, titleHint = title)
                CloudstreamPluginLoader.queryLoadedPlugins(
                    title = title,
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                )
            }
        }

        val youtubioDeferred = async {
            val ytEnabled = LocalSourcesStore.getAddons().any {
                (it.id.equals("youtubio", true) || it.manifestUrl.contains("youtubio", true)) && it.enabled
            }
            if (!ytEnabled || (!id.startsWith("yt_id:", true) && title.isNullOrBlank())) {
                emptyList()
            } else fetchCachedSourceStreams(
                id = "youtubio",
                name = "YouTubio (YouTube)",
                cacheKey = "streams|youtubio|$type|$stremioTargetId",
                forceRefresh = forceRefresh,
                isPrefetch = isPrefetch,
                timeoutMs = 12_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                YouTubioClient.resolveFullVideoStreams(
                    id = id,
                    title = title,
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                )
            }
        }

        val merged = (ftpDeferred.await() +
            embyBdixDeferred.await() +
            cs3Deferred.await() +
            youtubioDeferred.await() +
            movieBoxDeferred.await() +
            dramachiDeferred.await() +
            stremioDeferred.await())
            .filter { StreamUrlResolver.isInspectableStream(it) }
            .distinctBy {
                "${it.addonId.orEmpty()}|${it.url.orEmpty()}|${it.rawUrl.orEmpty()}|${it.externalUrl.orEmpty()}|${it.infoHash.orEmpty()}|${it.ytId.orEmpty()}|${it.name.orEmpty()}|${it.title.orEmpty()}"
            }
        AppLogger.streams("fetchStreamsStreaming merged=${merged.size} for id=$id")
        merged
    }

    open suspend fun retrySingleStreamSource(
        sourceId: String,
        type: String,
        id: String,
        meta: Meta? = null,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
        onAddonStatus: suspend (AddonScanStatus) -> Unit,
    ): List<Stream> = coroutineScope {
        if (CloudstreamPluginLoader.isCs3Id(id)) {
            return@coroutineScope fetchCachedSourceStreams(
                id = "cs3-dex",
                name = "CloudStream (.cs3)",
                cacheKey = "streams|cs3-id|$id",
                forceRefresh = true,
                isPrefetch = false,
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                CloudstreamPluginLoader.fetchStreamsForCs3Id(id)
            }
        }
        if (sourceId == "cs-direct" || DirectSiteScrapers.isCustomScrapedId(id)) {
            val t0 = System.currentTimeMillis()
            val providerTitle = if (id.startsWith("cs:film1k:", ignoreCase = true)) "Film1K" else "Direct Site Extractor"
            onAddonStatus(AddonScanStatus(id = "cs-direct", name = providerTitle, status = "loading"))
            val outcome = try {
                DirectSiteScrapers.getCustomStreamsDetailed(id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DirectSiteScrapers.CustomStreamsResult(
                    streams = emptyList(),
                    errorReason = e.localizedMessage ?: "No playable source found on the page",
                )
            }
            val inspectable = outcome.streams.filter { StreamUrlResolver.isInspectableStream(it) }
            onAddonStatus(
                AddonScanStatus(
                    id = "cs-direct",
                    name = providerTitle,
                    status = if (inspectable.isNotEmpty()) "ok" else "error",
                    count = inspectable.size,
                    latencyMs = System.currentTimeMillis() - t0,
                    error = if (inspectable.isNotEmpty()) null else (outcome.errorReason ?: "No playable source found on the page"),
                )
            )
            if (inspectable.isNotEmpty()) {
                onStreamsBatch?.invoke(inspectable)
            }
            return@coroutineScope inspectable
        }

        val isSeries = type.equals("series", true) || type.equals("tv", true)
        val (baseId, season, episode) = extractSeriesTarget(id, isSeries)

        val resolvedMeta = meta ?: runCatching { fetchMeta(type, baseId) }.getOrNull()
        val imdbBase = resolvedMeta?.imdbId?.takeIf { it.startsWith("tt") } ?: baseId.takeIf { it.startsWith("tt") }
        val isExplicitMetaVideoId = resolvedMeta?.safeVideos?.any { !it.id.isNullOrBlank() && it.id == id } == true
        val stremioTargetId = when {
            isSeries && isExplicitMetaVideoId -> id
            isSeries && id.startsWith("tt", ignoreCase = true) && id.count { it == ':' } >= 2 -> id
            imdbBase != null && isSeries -> "$imdbBase:${season.coerceAtLeast(0)}:${episode.coerceAtLeast(1)}"
            imdbBase != null -> imdbBase
            else -> id
        }
        val title = resolvedMeta?.displayTitle?.takeIf { it != "Untitled" }.orEmpty()
        val year = resolvedMeta?.displayYear?.takeIf { it.length >= 4 }

        when (sourceId) {
            "moviebox-tui" -> if (title.isBlank()) emptyList() else fetchCachedSourceStreams(
                id = "moviebox-tui",
                name = "MovieBox Sources",
                cacheKey = "streams|moviebox-tui|$type|$stremioTargetId",
                forceRefresh = true,
                isPrefetch = false,
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                MovieBoxDramachiClient.getMovieBoxStreams(
                    title = title,
                    year = year,
                    type = if (isSeries) "series" else "movie",
                    season = season,
                    episode = episode,
                    explicitId = id.takeIf { it.startsWith("mb:") },
                )
            }
            "dramachi" -> if (title.isBlank()) emptyList() else fetchCachedSourceStreams(
                id = "dramachi",
                name = "Dramachi",
                cacheKey = "streams|dramachi|$type|$stremioTargetId",
                forceRefresh = true,
                isPrefetch = false,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                MovieBoxDramachiClient.getDramachiStreams(
                    title = title,
                    type = if (isSeries) "series" else "movie",
                    season = season,
                    episode = episode,
                    explicitId = id.takeIf { it.startsWith("dr:") },
                )
            }
            "custom-ftp" -> if (title.isBlank()) emptyList() else fetchWithTimeoutStatus(
                id = "custom-ftp",
                name = "Custom FTP Servers",
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                ftpScanner.searchServersForTitle(
                    servers = LocalSourcesStore.getFtpServers(),
                    title = title,
                    year = year,
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                ).map { p ->
                    Stream(
                        url = p.url,
                        rawUrl = p.url,
                        name = "[CustomFTP] ${p.serverLabel}",
                        title = p.detailsLine,
                        quality = p.qualityBadge,
                        size = p.sizeBadge,
                        sound = p.audioBadge,
                        addonId = "custom-ftp",
                        addonName = "Custom FTP Servers",
                        serverName = p.serverLabel,
                        behaviorHints = BehaviorHints(
                            notWebReady = p.preferLibVlc,
                            proxyHeaders = if (p.headers.isNotEmpty()) ProxyHeaders(p.headers) else null,
                        ),
                    )
                }
            }
            "bdix-emby" -> if (title.isBlank()) emptyList() else fetchWithTimeoutStatus(
                id = "bdix-emby",
                name = "Emby & BDIX FTP",
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                embyAndBdixClient.searchEmbyAndBdix(
                    embyServers = LocalSourcesStore.getEmbyServers(),
                    title = title,
                    imdbId = imdbBase,
                    year = year,
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                )
            }
            "cs3-dex" -> if (title.isBlank()) emptyList() else fetchCachedSourceStreams(
                id = "cs3-dex",
                name = "CloudStream (.cs3)",
                cacheKey = "streams|cs3-dex|$type|$stremioTargetId",
                forceRefresh = true,
                isPrefetch = false,
                timeoutMs = 18_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                val repos = LocalSourcesStore.getCloudStreamRepos()
                val hydratedRepos = if (repos.any { it.enabled && it.plugins.isEmpty() }) {
                    withTimeoutOrNull(4_500L) { cloudStreamClient.hydrateReposIfNeeded(repos) } ?: repos
                } else repos
                CloudstreamPluginLoader.ensureEnabledPluginsLoaded(
                    LocalSourcesStore.prioritizeRepos(hydratedRepos),
                    titleHint = title,
                )
                CloudstreamPluginLoader.queryLoadedPlugins(
                    title = title,
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                )
            }
            "youtubio" -> if (!id.startsWith("yt_id:", true) && title.isBlank()) emptyList() else fetchCachedSourceStreams(
                id = "youtubio",
                name = "YouTubio (YouTube)",
                cacheKey = "streams|youtubio|$type|$stremioTargetId",
                forceRefresh = true,
                isPrefetch = false,
                timeoutMs = 12_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                YouTubioClient.resolveFullVideoStreams(
                    id = id,
                    title = title.ifBlank { null },
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                )
            }
            else -> StremioAddonManager.fetchStreamsFromSingleAddon(
                addonId = sourceId,
                type = type,
                streamId = stremioTargetId,
                onStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            )
        }
    }

    private suspend fun fetchCachedSourceStreams(
        id: String,
        name: String,
        cacheKey: String,
        forceRefresh: Boolean,
        isPrefetch: Boolean,
        timeoutMs: Long = 9_500L,
        onAddonStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)?,
        block: suspend () -> List<Stream>,
    ): List<Stream> {
        val t0 = System.currentTimeMillis()
        onAddonStatus(AddonScanStatus(id = id, name = name, status = "loading"))
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getStreamsFreshTtlMs(),
            staleMs = PrefsStore.getStreamsStaleTtlMs(),
        )
        return try {
            val res = HttpCacheRepository.cachedFetchTyped<List<Stream>>(
                key = cacheKey,
                kind = CacheKind.STREAMS,
                ttl = ttl,
                addonId = id,
                forceRefresh = forceRefresh,
                timeoutMs = timeoutMs,
                alwaysRevalidateOnHit = !forceRefresh && !isPrefetch,
                onRefreshed = { fresh ->
                    val inspectable = fresh.filter { StreamUrlResolver.isInspectableStream(it) }
                        .map { it.copy(fromStaleCache = false) }
                    if (inspectable.isNotEmpty()) {
                        onStreamsBatch?.invoke(inspectable)
                        onAddonStatus(
                            AddonScanStatus(
                                id = id,
                                name = name,
                                status = "ok",
                                count = inspectable.size,
                                latencyMs = System.currentTimeMillis() - t0,
                            )
                        )
                    }
                },
                fetcher = { _ ->
                    val raw = block()
                    val inspectable = raw.filter { StreamUrlResolver.isInspectableStream(it) }
                    val hasSensitiveAuth = inspectable.any { st ->
                        val hdrs = st.behaviorHints?.proxyHeaders?.request.orEmpty()
                        HttpClients.hasSensitiveAuthHeaders(hdrs)
                    }
                    HttpCacheEngine.RawFetchPayload(
                        body = HttpClients.gson.toJson(inspectable),
                        isEmptyPayload = inspectable.isEmpty(),
                        hasAuthHeader = hasSensitiveAuth,
                    )
                },
            )
            val ms = System.currentTimeMillis() - t0
            if (res == null) {
                onAddonStatus(AddonScanStatus(id = id, name = name, status = "error", count = 0, latencyMs = ms, error = "Failed"))
                emptyList()
            } else {
                val mapped = res.value.filter { StreamUrlResolver.isInspectableStream(it) }
                    .map { it.copy(fromStaleCache = res.isStale) }
                AppLogger.streams("source=$id status=${if (mapped.isNotEmpty()) "ok" else "empty"} cache=${res.status.name} count=${mapped.size} (${ms}ms)")
                onAddonStatus(
                    AddonScanStatus(
                        id = id,
                        name = name,
                        status = if (mapped.isNotEmpty()) "ok" else "empty",
                        count = mapped.size,
                        latencyMs = ms,
                    )
                )
                if (mapped.isNotEmpty()) {
                    onStreamsBatch?.invoke(mapped)
                }
                mapped
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val ms = System.currentTimeMillis() - t0
            AppLogger.streamsError("source=$id failed", e)
            onAddonStatus(AddonScanStatus(id = id, name = name, status = "error", count = 0, latencyMs = ms, error = e.localizedMessage ?: "Failed"))
            emptyList()
        }
    }

    private suspend fun fetchWithTimeoutStatus(
        id: String,
        name: String,
        timeoutMs: Long = 9_500L,
        onAddonStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)?,
        block: suspend () -> List<Stream>,
    ): List<Stream> {
        val t0 = System.currentTimeMillis()
        onAddonStatus(AddonScanStatus(id = id, name = name, status = "loading"))
        return try {
            val res = withTimeout(timeoutMs) { block() }
            val inspectable = res.filter { StreamUrlResolver.isInspectableStream(it) }
            val ms = System.currentTimeMillis() - t0
            AppLogger.streams("source=$id status=${if (inspectable.isNotEmpty()) "ok" else "empty"} raw=${res.size} kept=${inspectable.size} (${ms}ms)")
            onAddonStatus(
                AddonScanStatus(
                    id = id,
                    name = name,
                    status = if (inspectable.isNotEmpty()) "ok" else "empty",
                    count = inspectable.size,
                    latencyMs = ms,
                )
            )
            if (inspectable.isNotEmpty()) {
                onStreamsBatch?.invoke(inspectable)
            }
            inspectable
        } catch (_: TimeoutCancellationException) {
            val ms = System.currentTimeMillis() - t0
            AppLogger.streams("source=$id timed out (${timeoutMs / 1000}s)")
            onAddonStatus(
                AddonScanStatus(
                    id = id,
                    name = name,
                    status = "error",
                    count = 0,
                    latencyMs = ms,
                    error = "Timed out (${timeoutMs / 1000}s)",
                )
            )
            emptyList()
        } catch (e: Exception) {
            val ms = System.currentTimeMillis() - t0
            AppLogger.streamsError("source=$id failed", e)
            onAddonStatus(
                AddonScanStatus(
                    id = id,
                    name = name,
                    status = "error",
                    count = 0,
                    latencyMs = ms,
                    error = e.localizedMessage ?: "Failed",
                )
            )
            emptyList()
        }
    }

    // ─── Unified Providers & Resources (Settings Tab Parity) ───
    suspend fun fetchUnifiedProviderResources(): List<ProviderResourceItem> {
        val list = mutableListOf<ProviderResourceItem>()
        val directStates = LocalSourcesStore.getDirectProviderStates()

        val directDefs = listOf(
            Triple(LocalSourcesStore.PROVIDER_MOVIEBOX, "MovieBox Sources", "Signed multi-CDN direct streams, dubs & external captions"),
            Triple(LocalSourcesStore.PROVIDER_DRAMACHI, "Dramachi", "Fast Asian drama, movie & anime CDN episodes"),
            Triple(LocalSourcesStore.PROVIDER_BDIX_FTP, "BDIX FTP & IBCCT", "Bangladesh BDIX mirrors (Discovery, CTG, Circle, Cloud, Ghuri, IBCCT)"),
            Triple(LocalSourcesStore.PROVIDER_EMBY_SERVERS, "Emby Media Servers", "RoarZone & custom Emby servers via X-Emby-Token"),
            Triple(LocalSourcesStore.PROVIDER_CUSTOM_FTP, "Custom FTP Scanners", "On-device Jsoup HTML directory listing scrapers"),
        )
        directDefs.forEach { (id, name, desc) ->
            val cat = if (id == LocalSourcesStore.PROVIDER_BDIX_FTP || id == LocalSourcesStore.PROVIDER_CUSTOM_FTP || id == LocalSourcesStore.PROVIDER_EMBY_SERVERS) "bdix" else "direct"
            list.add(
                ProviderResourceItem(
                    id = id,
                    name = name,
                    category = cat,
                    groupName = "Built-in Direct Engines",
                    description = desc,
                    enabled = directStates[id] ?: true,
                    builtin = true,
                )
            )
        }

        fetchAddons().forEach { addon ->
            list.add(
                ProviderResourceItem(
                    id = "stremio:${addon.id}",
                    name = addon.name.ifBlank { addon.id },
                    category = "stremio",
                    groupName = "Stremio & Nuvio Addons",
                    description = addon.url,
                    enabled = addon.enabled,
                    builtin = addon.builtin,
                )
            )
        }

        val repos = runCatching { fetchCloudStreamRepos().repos }.getOrElse { LocalSourcesStore.getCloudStreamRepos() }
        repos.forEach { repo ->
            repo.plugins.forEach { plugin ->
                val isBdix = repo.name.contains("bdix", true) ||
                    repo.name.contains("redowan", true) ||
                    Regex("dhaka|icc|bdix|bangla|ctg|roar", RegexOption.IGNORE_CASE).containsMatchIn(plugin.name)
                list.add(
                    ProviderResourceItem(
                        id = "cs:${repo.id}:${plugin.pluginKey}",
                        name = plugin.name,
                        category = if (isBdix) "bdix" else "cloudstream",
                        groupName = repo.name,
                        description = if (plugin.tvTypes.isNotEmpty()) plugin.tvTypes.joinToString(", ") else "CloudStream Extension",
                        language = plugin.language,
                        enabled = plugin.enabled,
                        repoId = repo.id,
                        pluginKey = plugin.pluginKey,
                        cs3Url = plugin.url,
                    )
                )
            }
        }
        return list
    }

    fun toggleProviderResource(item: ProviderResourceItem) {
        when {
            item.id.startsWith("stremio:") -> {
                val addonId = item.id.removePrefix("stremio:")
                val toggled = LocalSourcesStore.toggleAddon(addonId)
                StremioAddonManager.invalidateManifestCache(toggled?.manifestUrl)
            }
            item.id.startsWith("cs:") && item.repoId != null && item.pluginKey != null -> {
                toggleCloudStreamPlugin(item.repoId, item.pluginKey)
            }
            else -> {
                LocalSourcesStore.setDirectProviderEnabled(item.id, !item.enabled)
            }
        }
    }

    fun setProviderResourcesBatch(items: List<ProviderResourceItem>, enabled: Boolean) {
        val stremioIds = items.filter { it.id.startsWith("stremio:") }
            .map { it.id.removePrefix("stremio:") }.toSet()
        val directIds = items.filter { !it.id.startsWith("stremio:") && !it.id.startsWith("cs:") }
            .map { it.id }.toSet()
        val csIds = items.filter { it.id.startsWith("cs:") }
            .map { it.id }.toSet()

        if (stremioIds.isNotEmpty()) {
            LocalSourcesStore.setAddonsEnabledBatch(stremioIds, enabled)
            StremioAddonManager.invalidateManifestCache(null)
        }
        if (directIds.isNotEmpty()) LocalSourcesStore.setDirectProvidersEnabledBatch(directIds, enabled)
        if (csIds.isNotEmpty()) LocalSourcesStore.setCloudStreamPluginsEnabledBatch(csIds, enabled)
    }

    // ─── Stremio / Nuvio Addons (Local StremioAddonManager) ───
    fun fetchAddons(): List<AddonInfo> = StremioAddonManager.getInstalledAddons()

    suspend fun fetchAddonsHealth(forceRefresh: Boolean = false): List<AddonHealthItem> =
        StremioAddonManager.checkHealth(forceRefresh = forceRefresh)

    suspend fun refreshAddons(): List<AddonInfo> = StremioAddonManager.refreshAllManifests()

    suspend fun addAddon(url: String, name: String? = null): AddonInfo =
        StremioAddonManager.installAddon(url, name)

    fun removeAddon(id: String): Boolean = StremioAddonManager.removeAddon(id)

    fun toggleAddon(id: String): AddonInfo = StremioAddonManager.toggleAddon(id)

    suspend fun loadCs3Plugin(plugin: CloudStreamPlugin): LoadedCs3PluginInfo =
        CloudstreamPluginLoader.downloadAndLoadPlugin(plugin)

    fun unloadCs3Plugin(pluginKey: String) =
        CloudstreamPluginLoader.unloadPlugin(pluginKey)

    fun getLoadedCs3Keys(): Set<String> =
        CloudstreamPluginLoader.getLoadedPluginKeys()

    // ─── Custom FTP & Emby Servers ───
    fun fetchFtpServers(): List<String> = LocalSourcesStore.getFtpServers()
    fun addFtpServer(url: String): List<String> = LocalSourcesStore.addFtpServer(url)
    fun removeFtpServer(url: String): List<String> = LocalSourcesStore.removeFtpServer(url)

    fun fetchEmbyServers(): List<EmbyServerConfig> = LocalSourcesStore.getEmbyServers()
    fun addEmbyServer(
        name: String,
        serverUrl: String,
        apiKey: String,
        username: String,
        password: String,
    ): List<EmbyServerConfig> = LocalSourcesStore.addEmbyServer(name, serverUrl, apiKey, username, password)

    fun toggleEmbyServer(id: String): List<EmbyServerConfig> = LocalSourcesStore.toggleEmbyServer(id)
    fun removeEmbyServer(id: String): List<EmbyServerConfig> = LocalSourcesStore.removeEmbyServer(id)

    // ─── CloudStream Repositories (Local SharedPreferences + OkHttp) ───
    suspend fun fetchCloudStreamRepos(): CloudStreamReposResponse {
        val hydrated = cloudStreamClient.hydrateReposIfNeeded(LocalSourcesStore.getCloudStreamRepos())
        return CloudStreamReposResponse(
            repos = hydrated,
            masterEnabled = LocalSourcesStore.isCloudStreamMasterEnabled(),
        )
    }

    fun toggleCloudStreamMaster(): CloudStreamActionResponse {
        val next = !LocalSourcesStore.isCloudStreamMasterEnabled()
        LocalSourcesStore.setCloudStreamMasterEnabled(next)
        return CloudStreamActionResponse(
            success = true,
            masterEnabled = next,
            repos = LocalSourcesStore.getCloudStreamRepos(),
        )
    }

    suspend fun addCloudStreamRepo(url: String): CloudStreamActionResponse {
        val repo = cloudStreamClient.fetchRepo(url)
        val current = LocalSourcesStore.getCloudStreamRepos().toMutableList()
        if (current.none { it.url.equals(repo.url, ignoreCase = true) }) {
            current.add(repo)
            LocalSourcesStore.saveCloudStreamRepos(current)
        }
        val newCatalogKeys = buildCatalogDefsForRepo(repo)
            .filterNot { it.isAdult }
            .map { it.catalogKey }
        PrefsStore.appendHomeSectionsIfCustomized(newCatalogKeys)
        AppLogger.addon("addCloudStreamRepo saved name=${repo.name}, plugins=${repo.plugins.size}, autoEnabledCatalogKeys=${newCatalogKeys.size}")
        return CloudStreamActionResponse(
            success = true,
            repo = repo,
            repos = current,
            masterEnabled = LocalSourcesStore.isCloudStreamMasterEnabled(),
        )
    }

    fun removeCloudStreamRepo(id: String): CloudStreamActionResponse {
        val updated = LocalSourcesStore.getCloudStreamRepos().filterNot { it.id == id }
        LocalSourcesStore.saveCloudStreamRepos(updated)
        return CloudStreamActionResponse(success = true, repos = updated)
    }

    fun toggleCloudStreamRepo(id: String): CloudStreamActionResponse {
        val updated = LocalSourcesStore.getCloudStreamRepos().map { r ->
            if (r.id == id) r.copy(enabled = !r.enabled) else r
        }
        LocalSourcesStore.saveCloudStreamRepos(updated)
        return CloudStreamActionResponse(success = true, repos = updated)
    }

    fun toggleCloudStreamPlugin(repoId: String, pluginKey: String): CloudStreamActionResponse {
        val updated = LocalSourcesStore.getCloudStreamRepos().map { repo ->
            if (repo.id == repoId) {
                repo.copy(
                    plugins = repo.plugins.map { p ->
                        if (p.pluginKey == pluginKey) p.copy(enabled = !p.enabled) else p
                    }
                )
            } else repo
        }
        LocalSourcesStore.saveCloudStreamRepos(updated)
        return CloudStreamActionResponse(success = true, repos = updated)
    }

    fun enableAllCloudStreamPlugins(repoId: String): CloudStreamActionResponse =
        setAllCloudStreamPlugins(repoId, enabled = true)

    fun disableAllCloudStreamPlugins(repoId: String): CloudStreamActionResponse =
        setAllCloudStreamPlugins(repoId, enabled = false)

    fun setAllCloudStreamPluginsGlobally(enabled: Boolean): CloudStreamActionResponse {
        val updated = LocalSourcesStore.getCloudStreamRepos().map { repo ->
            repo.copy(plugins = repo.plugins.map { it.copy(enabled = enabled) })
        }
        LocalSourcesStore.saveCloudStreamRepos(updated)
        return CloudStreamActionResponse(success = true, repos = updated)
    }

    private fun setAllCloudStreamPlugins(repoId: String, enabled: Boolean): CloudStreamActionResponse {
        val updated = LocalSourcesStore.getCloudStreamRepos().map { repo ->
            if (repo.id == repoId) {
                repo.copy(plugins = repo.plugins.map { it.copy(enabled = enabled) })
            } else repo
        }
        LocalSourcesStore.saveCloudStreamRepos(updated)
        return CloudStreamActionResponse(success = true, repos = updated)
    }

    // ─── IPTV & Live TV (Local SharedPreferences + OkHttp) ───
    fun fetchIptvPlaylists(): List<IptvPlaylist> = LocalSourcesStore.getIptvPlaylists()

    suspend fun addIptvPlaylist(request: AddIptvPlaylistRequest): List<IptvPlaylist> =
        iptvClient.addAndLoadPlaylist(request)

    suspend fun removeIptvPlaylist(id: String): List<IptvPlaylist> {
        return LocalSourcesStore.removeIptvPlaylist(id)
    }

    suspend fun toggleIptvPlaylist(id: String): List<IptvPlaylist> {
        val updated = LocalSourcesStore.toggleIptvPlaylist(id)
        val toggled = updated.firstOrNull { it.id == id }
        if (toggled?.enabled == true && LocalSourcesStore.getCachedChannelsForPlaylist(id).isEmpty()) {
            iptvClient.refreshSinglePlaylist(toggled)
            return LocalSourcesStore.getIptvPlaylists()
        }
        return updated
    }

    suspend fun toggleIptvPlaylistAdult(id: String): List<IptvPlaylist> {
        return LocalSourcesStore.toggleIptvPlaylistAdult(id)
    }

    suspend fun restoreDefaultIptvPlaylists(): List<IptvPlaylist> {
        LocalSourcesStore.restoreDefaultIptvPlaylists()
        iptvClient.refreshAllChannels(forceRefresh = false)
        return LocalSourcesStore.getIptvPlaylists()
    }

    suspend fun retryIptvPlaylist(id: String): List<IptvPlaylist> {
        val pl = LocalSourcesStore.getIptvPlaylists().firstOrNull { it.id == id } ?: return fetchIptvPlaylists()
        iptvClient.refreshSinglePlaylist(pl)
        return LocalSourcesStore.getIptvPlaylists()
    }

    suspend fun refreshIptvChannels(
        onBatch: ((List<IptvChannel>) -> Unit)? = null,
    ): IptvRefreshResponse {
        val channels = iptvClient.refreshAllChannels(forceRefresh = true, onBatch = onBatch)
        return IptvRefreshResponse(
            success = true,
            count = channels.size,
            playlists = LocalSourcesStore.getIptvPlaylists(),
        )
    }

    suspend fun fetchIptvChannels(
        category: String = "",
        search: String = "",
        onBatch: ((List<IptvChannel>) -> Unit)? = null,
    ): IptvChannelsResponse {
        var channels = LocalSourcesStore.getCachedIptvChannels()
        val playlists = LocalSourcesStore.getIptvPlaylists()
        val now = System.currentTimeMillis()
        val anyMissingOrStale = playlists.any { pl ->
            pl.enabled && (
                LocalSourcesStore.getCachedChannelsForPlaylist(pl.id).isEmpty() ||
                    pl.lastFetchedAt <= 0L ||
                    (now - pl.lastFetchedAt) >= com.sakib.mymoviehouse.data.remote.DefaultIptvPlaylists.STALE_TTL_MS
                )
        }
        if (channels.isNotEmpty() && onBatch != null) {
            onBatch(channels)
        }
        if ((channels.isEmpty() && playlists.any { it.enabled }) || anyMissingOrStale) {
            channels = iptvClient.refreshAllChannels(forceRefresh = false, onBatch = onBatch)
        }
        val filtered = channels.filter { ch ->
            val catOk = category.isBlank() || category.equals("All", true) ||
                ch.category.equals(category, true) || ch.group.equals(category, true)
            val qOk = search.isBlank() || ch.name.contains(search, true)
            catOk && qOk
        }
        val cats = channels.mapNotNull { it.category ?: it.group }.distinct()
        return IptvChannelsResponse(
            total = filtered.size,
            channels = filtered,
            categories = cats,
            playlistStatuses = LocalSourcesStore.getIptvPlaylists(),
        )
    }

    suspend fun fetchIptvCategories(): List<String> =
        fetchIptvChannels().categories

    // No legacy PersistentApiCache namespace constants needed; all API caching uses Room HttpCacheRepository.
}

internal fun normalizeMetaSeasonsModel(meta: Meta): Meta {
    val videos = meta.safeVideos
    val existingSeasons = meta.safeSeasons
    if (videos.isEmpty()) {
        if (existingSeasons.isEmpty()) return meta
        val sortedExisting = existingSeasons
            .filter { it.seasonNumber > 0 || it.episodeCount > 0 || !it.name.isNullOrBlank() }
            .distinctBy { it.seasonNumber }
            .sortedWith(compareBy<Season> { if (it.seasonNumber > 0) 0 else 1 }.thenBy { it.seasonNumber })
        return meta.copy(seasons = sortedExisting)
    }

    val grouped = videos.groupBy { it.season ?: 1 }
    val existingByNum = existingSeasons.associateBy { it.seasonNumber }
    val allSeasonNums = (grouped.keys + existingByNum.keys).distinct()
    val mergedSeasons = allSeasonNums.mapNotNull { seasonNum ->
        val eps = grouped[seasonNum].orEmpty()
        val existing = existingByNum[seasonNum]
        if (seasonNum == 0 && eps.isEmpty() && (existing == null || existing.episodeCount <= 0)) {
            return@mapNotNull null
        }
        Season(
            seasonNumber = seasonNum,
            name = existing?.name?.takeIf { it.isNotBlank() }
                ?: if (seasonNum == 0) "Specials" else "Season $seasonNum",
            episodeCount = if (eps.isNotEmpty()) eps.size else (existing?.episodeCount ?: 0),
            poster = existing?.poster?.takeIf { it.isNotBlank() }
                ?: eps.firstOrNull { !it.thumbnail.isNullOrBlank() }?.thumbnail
                ?: meta.poster,
            airDate = existing?.airDate?.takeIf { it.isNotBlank() }
                ?: eps.firstOrNull { !it.released.isNullOrBlank() }?.released?.take(10),
        )
    }.sortedWith(compareBy<Season> { if (it.seasonNumber > 0) 0 else 1 }.thenBy { it.seasonNumber })

    val positiveSeasonCount = mergedSeasons.count { it.seasonNumber > 0 }
    return meta.copy(
        seasons = mergedSeasons,
        totalSeasons = if (positiveSeasonCount > 0) positiveSeasonCount else mergedSeasons.size,
        totalEpisodes = maxOf(meta.totalEpisodes ?: 0, videos.size),
    )
}

internal fun extractSeriesTarget(id: String, isSeries: Boolean): Triple<String, Int, Int> {
    val parts = id.split(":")
    if (!isSeries) {
        return Triple(id, 0, 0)
    }
    if (parts.size >= 3) {
        val last = parts.last().toIntOrNull()
        val secondLast = parts[parts.size - 2].toIntOrNull()
        if (last != null && secondLast != null && secondLast in 0..500 && last in 0..5000) {
            return Triple(parts.dropLast(2).joinToString(":"), secondLast, last)
        }
    }
    val base = if (parts.size >= 2 && (id.startsWith("tmdb:", true) || id.startsWith("mb:", true) || id.startsWith("dr:", true))) {
        "${parts[0]}:${parts[1]}"
    } else {
        parts.firstOrNull().orEmpty()
    }
    return Triple(base, 1, 1)
}

private fun videoBelongsToSeries(videoId: String?, candidateBaseIds: List<String>): Boolean {
    if (videoId.isNullOrBlank()) return true // synthetic id will be rebuilt as baseId:season:episode
    val v = videoId.trim()
    if (!v.contains(':')) return true
    val prefix = v.substringBefore(':')
    return candidateBaseIds.any { cid ->
        val cPrefix = cid.substringBefore(':')
        prefix.equals(cPrefix, ignoreCase = true) ||
            prefix.equals(cid, ignoreCase = true) ||
            v.startsWith("$cid:", ignoreCase = true)
    }
}
