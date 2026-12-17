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
import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.mergeCastLists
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
import android.content.Context
import android.net.Uri
import com.sakib.mymoviehouse.data.remote.ApiErrorParser
import com.sakib.mymoviehouse.data.remote.CloudStreamClient
import com.sakib.mymoviehouse.data.remote.CloudStreamVotingApi
import com.sakib.mymoviehouse.data.remote.CloudstreamPluginLoader
import com.sakib.mymoviehouse.data.remote.Cs3BatchResult
import com.sakib.mymoviehouse.data.remote.Cs3VoteResult
import com.sakib.mymoviehouse.data.remote.DirectSiteScrapers
import com.sakib.mymoviehouse.data.remote.EmbyAndBdixClient
import com.sakib.mymoviehouse.data.remote.FourKhdHubClient
import com.sakib.mymoviehouse.data.remote.FtpDirectoryScanner
import com.sakib.mymoviehouse.data.remote.HttpClients
import com.sakib.mymoviehouse.data.remote.IptvClient
import com.sakib.mymoviehouse.data.remote.LoadedCs3PluginInfo
import com.sakib.mymoviehouse.data.remote.MovieBoxDramachiClient
import com.sakib.mymoviehouse.data.remote.ResolvedTrailer
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.remote.StremioAddonManager
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.MediaImageUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class SearchSourceState {
    LOADING,
    OK,
    EMPTY,
    TIMED_OUT,
    ERROR,
}

data class SearchSourceStatus(
    val sourceId: String,
    val label: String,
    val state: SearchSourceState,
    val count: Int = 0,
    val error: String? = null,
)

/**
 * 100% standalone on-device repository orchestrating Stremio/Nuvio Addons (including Cinemeta),
 * MovieBox, Dramachi, Custom FTP (Jsoup HTML listings), Emby (X-Emby-Token),
 * BDIX + IBCCT scrapers, CloudStream (.cs3 DexClassLoader + direct site scrapers + 127.0.0.1:8080),
 * and IPTV (M3U URL / Raw / File + Xtream).
 */
open class HomeRepository {

    private val ftpScanner = FtpDirectoryScanner()
    private val embyAndBdixClient = EmbyAndBdixClient()
    private val iptvClient = IptvClient()
    private val cloudStreamClient = CloudStreamClient()
    private val recentPreviewMetas = ConcurrentHashMap<String, Meta>()
    private val personPhotoCache = ConcurrentHashMap<String, String>()
    private val tvmazeCastCache = ConcurrentHashMap<String, Map<String, String>>()

    open fun rememberPreviewMeta(id: String, preview: Meta?) {
        if (preview == null || id.isBlank()) return
        val normalized = preview.withNormalizedFallbackFields()
        recentPreviewMetas[id] = normalized
        val base = id.substringBefore(":")
        if (base.isNotBlank()) recentPreviewMetas[base] = normalized
    }

    // ─── Local Config ───
    fun fetchConfig(): AppConfig {
        return AppConfig(
            addons = fetchAddons(),
            homeCatalogSections = PrefsStore.getEnabledHomeSections(),
        )
    }

    suspend fun saveConfig(
        homeCatalogSections: List<String>? = null,
    ): SaveConfigResponse {
        if (homeCatalogSections != null) {
            PrefsStore.setEnabledHomeSections(homeCatalogSections)
        }
        return SaveConfigResponse(success = true, config = fetchConfig())
    }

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
        val stremioJob = async {
            runCatching { StremioAddonManager.fetchAddonHomeCatalogs(forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
                .filter { it.safeItems.isNotEmpty() }
        }
        val customCsJob = async {
            if (!LocalSourcesStore.isCloudStreamMasterEnabled()) return@async emptyList()
            val repos = withTimeoutOrNull(4_500L) {
                runCatching { fetchCloudStreamRepos().repos }.getOrDefault(emptyList())
            }.orEmpty()
            val userRepoDefs = repos.filter { it.enabled && !it.builtin }
                .flatMap { buildCatalogDefsForRepo(it) }
                .filterNot { it.isAdult }
                .take(8)
            userRepoDefs.map { def ->
                async {
                    val items = withTimeoutOrNull(4_000L) {
                        runCatching {
                            fetchCatalogItems(def.addonId.orEmpty(), def.type, def.id, forceRefresh = forceRefresh)
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                    def.copy(items = items)
                }
            }.awaitAll().filter { it.safeItems.isNotEmpty() }
        }
        val stremioRows = stremioJob.await()
        val customCsRows = customCsJob.await()
        (stremioRows + customCsRows).distinctBy { it.catalogKey }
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
        val repos = withTimeoutOrNull(5_000L) {
            runCatching { fetchCloudStreamRepos().repos }.getOrDefault(emptyList())
        } ?: LocalSourcesStore.getCloudStreamRepos()
        val repoDefs = repos.filter { it.enabled }
            .flatMap { buildCatalogDefsForRepo(it) }

        val builtInAdultDefs = listOf(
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
            Catalog(
                addonId = "cloudstream-aznude",
                addonName = "[CloudStream] AzNude",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "AzNude",
                sourceType = "cloudstream",
                id = "cs_aznude_trending",
                type = "movie",
                name = "AzNude Trending (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-xnxx",
                addonName = "[CloudStream] XNXX",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "XNXX",
                sourceType = "cloudstream",
                id = "cs_xnxx",
                type = "movie",
                name = "XNXX (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-xhamster",
                addonName = "[CloudStream] XHamster",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "XHamster",
                sourceType = "cloudstream",
                id = "cs_xhamster",
                type = "movie",
                name = "XHamster (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-pornhub",
                addonName = "[CloudStream] Pornhub",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "Pornhub",
                sourceType = "cloudstream",
                id = "cs_pornhub",
                type = "movie",
                name = "Pornhub (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-javporn",
                addonName = "[CloudStream] JavPorn",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "JavPorn",
                sourceType = "cloudstream",
                id = "cs_javporn",
                type = "movie",
                name = "JavPorn (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-hentai",
                addonName = "[CloudStream] Hentai",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "Hentai",
                sourceType = "cloudstream",
                id = "cs_hentai",
                type = "movie",
                name = "Hentai (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-xvideos",
                addonName = "[CloudStream] Xvideos",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "Xvideos",
                sourceType = "cloudstream",
                id = "cs_xvideos",
                type = "movie",
                name = "Xvideos (18+)",
                genres = listOf("Adult"),
            ),
            Catalog(
                addonId = "cloudstream-eporner",
                addonName = "[CloudStream] Eporner",
                groupName = "[CloudStream] CXXX Adult Repository",
                repoName = "CXXX Adult Repository",
                pluginName = "Eporner",
                sourceType = "cloudstream",
                id = "cs_eporner",
                type = "movie",
                name = "Eporner (18+)",
                genres = listOf("Adult"),
            ),
        )

        (builtInAdultDefs + repoDefs).distinctBy { it.catalogKey }
    }

    private fun buildCatalogDefsForRepo(repo: CloudStreamRepo): List<Catalog> {
        val csCatalogDefs = mutableListOf<Catalog>()
        val lowerRepo = repo.name.lowercase()
        val groupLabel = "[CloudStream] ${repo.name}"
        for (plugin in repo.plugins.filter { it.enabled }) {
            val pName = plugin.name
            val lowerName = pName.lowercase()
            val isAdult = plugin.tvTypes.any { it.equals("NSFW", true) } ||
                Regex("(film1k|aznude|xnxx|xvideos|jav|cxxx|adult|porn|hentai|cam4|perverzija|desisins|eporner|xhamster)", RegexOption.IGNORE_CASE)
                    .containsMatchIn("$lowerName $lowerRepo")

            val supportsTv = !isAdult && plugin.tvTypes.any {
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
        if (addonId.startsWith("cloudstream-", ignoreCase = true) || catalogId.startsWith("cs_")) {
            val extraKey = extra.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
            val csCacheKey = "cs_catalog_v2|$addonId|$type|$catalogId|$extraKey"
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
                    // AzNude Trending row (cs_aznude_trending) loads Trending Movies,
                    // while default cs_aznude loads the exact date-wise daily playlist feed.
                    val hasExplicitFilter = extra.containsKey("section") ||
                        extra.containsKey("type") ||
                        extra.containsKey("category") ||
                        extra.containsKey("letter") ||
                        extra.containsKey("country") ||
                        extra.containsKey("dateSlug")
                    val effectiveExtra = when {
                        catalogId.equals("cs_aznude_trending", ignoreCase = true) && !hasExplicitFilter ->
                            extra + ("section" to "trending")
                        catalogId.equals("cs_aznude", ignoreCase = true) && !hasExplicitFilter ->
                            extra + ("section" to "daily")
                        else -> extra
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
                    val isAdultTarget = Regex(
                        "(film1k|aznude|xnxx|xhamster|pornhub|jav|hentai|xvideos|eporner|porn|adult|nsfw|cxxx|cam4|desi)",
                        RegexOption.IGNORE_CASE,
                    ).containsMatchIn(targetKey)
                    val plugin = matchedPlugin ?: CloudStreamPlugin(
                        internalName = targetKey,
                        name = targetKey,
                        tvTypes = if (isAdultTarget) listOf("NSFW") else listOf("Movie"),
                    )
                    val scraped = DirectSiteScrapers.fetchCloudStreamPluginCatalog(
                        plugin = plugin,
                        repoName = matchedRepoName,
                        type = type,
                        page = page,
                        extra = effectiveExtra,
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
    ): List<Meta> = coroutineScope {
        val query = platformName.trim()
        val lowerName = query.lowercase(Locale.ROOT)
        if (platformId.equals("ytpremium", ignoreCase = true) || lowerName.contains("youtube")) {
            return@coroutineScope emptyList()
        }
        val isAdultPlatform = category.equals("adult", ignoreCase = true) ||
            platformId.orEmpty().contains("adult", ignoreCase = true)
        if (isAdultPlatform) {
            val cacheKey = "platform_adult_v2|${platformId.orEmpty().lowercase(Locale.ROOT)}|$lowerName"
            val ttl = HttpCacheEngine.FetchTtl(
                freshMs = PrefsStore.getCatalogFreshTtlMs(),
                staleMs = PrefsStore.getCatalogStaleTtlMs(),
            )
            val cached = cancellableOrDefault(null) {
                HttpCacheRepository.cachedFetchTyped<List<Meta>>(
                    key = cacheKey,
                    kind = CacheKind.CATALOG,
                    ttl = ttl,
                    addonId = "platform_adult",
                    timeoutMs = 10_000L,
                    fetcher = { _ ->
                        val items = fetchAdultPlatformItems(platformName, lowerName, query, platformId)
                        HttpCacheEngine.RawFetchPayload(
                            body = HttpClients.gson.toJson(items),
                            isEmptyPayload = items.isEmpty(),
                        )
                    },
                )
            }
            return@coroutineScope cached?.value.orEmpty()
        }

        val addonMatchesDeferred = async {
            withTimeoutOrNull(5_000L) {
                cancellableOrDefault(emptyList()) { StremioAddonManager.searchEnabledAddons(query) }
            }.orEmpty()
        }
        val cinemetaDeferred = async {
            withTimeoutOrNull(4_500L) {
                cancellableOrDefault(emptyList()) { StremioAddonManager.searchCinemeta(query) }
            }.orEmpty()
        }
        val directDeferred = async {
            withTimeoutOrNull(4_500L) {
                when {
                    category.equals("anime", ignoreCase = true) || lowerName.contains("crunchy") || lowerName.contains("anime") ->
                        cancellableOrDefault(emptyList()) { MovieBoxDramachiClient.searchDramachi(query) }
                    category.equals("asian", ignoreCase = true) || lowerName.contains("iqiyi") || lowerName.contains("viki") || lowerName.contains("viu") ->
                        cancellableOrDefault(emptyList()) { MovieBoxDramachiClient.searchDramachi(query) }
                    else -> emptyList()
                }
            }.orEmpty()
        }
        val combined = (addonMatchesDeferred.await() + cinemetaDeferred.await() + directDeferred.await())
            .filterNot { meta ->
                meta.safeGenres.any { g ->
                    g.equals("Adult", true) || g.equals("XXX", true) || g.equals("18+", true)
                }
            }
            .map { it.withNormalizedFallbackFields() }
            .distinctBy { searchMetaKey(it) }
        if (combined.isNotEmpty()) {
            return@coroutineScope combined
        }

        val snapRows = cancellableOrDefault(emptyList()) {
            getCachedHomeSnapshot(allowStale = true)?.value?.homeRows.orEmpty()
        }
        snapRows
            .filterNot { it.isAdult }
            .flatMap { it.safeItems }
            .filter { item ->
                item.safeGenres.any { g -> g.contains(lowerName, ignoreCase = true) } ||
                    item.displayTitle.contains(lowerName, ignoreCase = true)
            }
            .distinctBy { searchMetaKey(it) }
            .take(20)
    }

    private suspend fun fetchAdultPlatformItems(
        platformName: String,
        lowerName: String,
        query: String,
        platformId: String?,
    ): List<Meta> = supervisorScope {
        withTimeoutOrNull(8_000L) {
            val pKey = (platformId.orEmpty() + " " + lowerName).lowercase(Locale.ROOT)
            val cleanedTerm = query
                .replace(Regex("\\([^)]*\\)"), " ")
                .replace(Regex("\\b(vip|18\\+|originals?)\\b", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            val brandQueries = buildList {
                when {
                    pKey.contains("altt") || pKey.contains("altbalaji") -> {
                        add("altbalaji")
                        add("alt balaji")
                        add("altt")
                    }
                    pKey.contains("ullu") -> add("ullu")
                    pKey.contains("vivamax") -> add("vivamax")
                    pKey.contains("kooku") -> add("kooku")
                    pKey.contains("desiflix") -> add("desiflix")
                    pKey.contains("neonx") -> add("neonx")
                    pKey.contains("moodx") -> add("moodx")
                    pKey.contains("hotx") -> add("hotx")
                    pKey.contains("hulchul") -> add("hulchul")
                    pKey.contains("primeflix") || pKey.contains("prime flix") -> {
                        add("primeflix")
                        add("prime flix")
                    }
                    pKey.contains("nueflicks") -> add("nueflicks")
                    pKey.contains("boomex") -> add("boomex")
                    pKey.contains("showx") -> add("showx")
                    pKey.contains("faphouse") -> add("faphouse")
                    pKey.contains("adulttime") -> {
                        add("adult time")
                        add("adulttime")
                    }
                    else -> if (cleanedTerm.isNotBlank()) add(cleanedTerm)
                }
            }.distinct()

            val primaryQuery = brandQueries.firstOrNull() ?: return@withTimeoutOrNull emptyList()
            val isYoutubeSpam: (Meta) -> Boolean = { m ->
                val aid = m.addonId.orEmpty().lowercase(Locale.ROOT)
                val t = m.displayTitle.lowercase(Locale.ROOT)
                aid.contains("youtubio") ||
                    m.id.startsWith("yt_id:", ignoreCase = true) ||
                    t.contains("kaise chalu kare") ||
                    t.contains("ott banned") ||
                    t.contains("mod apk") ||
                    t.contains("download app")
            }

            // Query only enabled dedicated 18+ sources for the exact brand; never fall back to
            // unrelated regional catalogs or generic popular feeds under a platform's name.
            val film1kBrandDeferred = async {
                if (pKey.contains("faphouse") || pKey.contains("adulttime")) emptyList()
                else cancellableOrDefault(emptyList()) {
                    DirectSiteScrapers.scrapeFilm1kCatalog(page = 1, searchQuery = primaryQuery)
                }
            }
            val epornerBrandDeferred = async {
                cancellableOrDefault(emptyList()) {
                    DirectSiteScrapers.scrapeEpornerCatalog(primaryQuery, 1)
                }
            }

            (film1kBrandDeferred.await() + epornerBrandDeferred.await())
                .filterNot(isYoutubeSpam)
                .filter { meta ->
                    MediaImageUrl.matchesPlatformBrand(
                        title = meta.displayTitle,
                        description = meta.description,
                        genres = meta.safeGenres,
                        addonName = meta.addonName,
                        brandQueries = brandQueries,
                    )
                }
                .distinctBy { searchMetaKey(it) }
                .take(24)
                .map { m ->
                    val mergedGenres = (m.safeGenres + listOf("Adult", platformName)).distinct()
                    m.copy(
                        addonName = m.addonName?.takeIf { s -> s.isNotBlank() } ?: platformName,
                        genres = mergedGenres,
                    ).withNormalizedFallbackFields()
                }
        }.orEmpty()
    }

    // ─── Search, Meta, Episodes, Credits, Similar ───
    open suspend fun search(query: String): List<Meta> = coroutineScope {
        val q = query.trim()
        if (q.isBlank()) return@coroutineScope emptyList()
        val searchKey = "search|${q.lowercase()}|${LocalSourcesStore.computeSourcesSignature()}"
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<Meta>>(
            key = searchKey,
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "search",
            fetcher = { _ ->
                val cinemetaDef = async { cancellableOrDefault(emptyList()) { StremioAddonManager.searchCinemeta(q) } }
                val addonSearchDef = async { cancellableOrDefault(emptyList()) { StremioAddonManager.searchEnabledAddons(q) } }
                val mbDef = async {
                    if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX)) {
                        cancellableOrDefault(emptyList()) { MovieBoxDramachiClient.searchMovieBox(q) }
                    } else emptyList()
                }
                val drDef = async {
                    if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_DRAMACHI)) {
                        cancellableOrDefault(emptyList()) { MovieBoxDramachiClient.searchDramachi(q) }
                    } else emptyList()
                }
                val fourKDef = async {
                    if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_4KHDHUB)) {
                        cancellableOrDefault(emptyList()) { FourKhdHubClient.search(q) }
                    } else emptyList()
                }
                val combined = (cinemetaDef.await() + addonSearchDef.await() + mbDef.await() + drDef.await() + fourKDef.await())
                    .distinctBy { searchMetaKey(it) }
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(combined),
                    isEmptyPayload = combined.isEmpty(),
                )
            },
        )
        cached?.value.orEmpty()
    }

    open suspend fun suggestMedia(query: String, limit: Int = 8): List<Meta> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val lowerQ = q.lowercase()

        val localCandidates = mutableListOf<Meta>()
        localCandidates.addAll(PrefsStore.watchlist.value)
        PrefsStore.continueWatching.value.forEach { wp ->
            if (wp.title.isNotBlank()) {
                localCandidates.add(
                    Meta(
                        id = wp.id,
                        type = wp.type.ifBlank { "movie" },
                        name = wp.title,
                        title = wp.title,
                        poster = wp.poster,
                        background = wp.backdrop,
                    )
                )
            }
        }
        val homeSnap = try {
            getCachedHomeSnapshot(allowStale = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
        homeSnap?.value?.homeRows?.forEach { row ->
            localCandidates.addAll(row.safeItems)
        }

        val localMatches = localCandidates
            .asSequence()
            .filter { it.displayTitle.contains(lowerQ, ignoreCase = true) }
            .distinctBy { searchMetaKey(it) }
            .sortedByDescending { it.displayTitle.startsWith(q, ignoreCase = true) }
            .take(limit)
            .toList()

        if (localMatches.size >= limit) {
            return localMatches.take(limit)
        }

        val remoteCinemeta = try {
            withTimeoutOrNull(2_200L) { StremioAddonManager.searchCinemeta(q) }.orEmpty()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            emptyList()
        }

        return (localMatches + remoteCinemeta)
            .distinctBy { searchMetaKey(it) }
            .sortedByDescending { it.displayTitle.startsWith(q, ignoreCase = true) }
            .take(limit)
    }

    open suspend fun searchProgressive(
        query: String,
        onSourceStatus: suspend (SearchSourceStatus) -> Unit,
        onSourceBatch: suspend (sourceId: String, items: List<Meta>) -> Unit,
    ): List<Meta> = coroutineScope {
        val q = query.trim()
        if (q.isBlank()) return@coroutineScope emptyList()

        val descriptors = buildSearchSourceDescriptors()
        if (descriptors.isEmpty()) return@coroutineScope emptyList()

        descriptors.forEach { src ->
            onSourceStatus(
                SearchSourceStatus(
                    sourceId = src.sourceId,
                    label = src.label,
                    state = SearchSourceState.LOADING,
                )
            )
        }

        val resultsLock = Mutex()
        val accumulated = linkedMapOf<String, Meta>()

        val jobs = descriptors.map { src ->
            async {
                val items = executeSingleSearchSource(
                    descriptor = src,
                    query = q,
                    onSourceStatus = onSourceStatus,
                )
                if (items.isNotEmpty()) {
                    resultsLock.withLock {
                        items.forEach { m -> accumulated.putIfAbsent(searchMetaKey(m), m) }
                    }
                    onSourceBatch(src.sourceId, items)
                }
                items
            }
        }
        jobs.awaitAll()
        resultsLock.withLock { accumulated.values.toList() }
    }

    open suspend fun retrySingleSearchSource(
        sourceId: String,
        query: String,
        onSourceStatus: suspend (SearchSourceStatus) -> Unit,
    ): List<Meta> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val descriptor = buildSearchSourceDescriptors(includeAllIfDisabled = true)
            .firstOrNull { it.sourceId == sourceId }
            ?: return emptyList()
        onSourceStatus(
            SearchSourceStatus(
                sourceId = descriptor.sourceId,
                label = descriptor.label,
                state = SearchSourceState.LOADING,
            )
        )
        return executeSingleSearchSource(descriptor, q, onSourceStatus)
    }

    private data class SearchSourceDescriptor(
        val sourceId: String,
        val label: String,
        val timeoutMs: Long,
        val block: suspend (String) -> List<Meta>,
    )

    private fun buildSearchSourceDescriptors(includeAllIfDisabled: Boolean = false): List<SearchSourceDescriptor> {
        val list = mutableListOf<SearchSourceDescriptor>()
        list.add(
            SearchSourceDescriptor(
                sourceId = "cinemeta",
                label = "Cinemeta",
                timeoutMs = 7_500L,
                block = { q -> StremioAddonManager.searchCinemeta(q) },
            )
        )
        if (includeAllIfDisabled || StremioAddonManager.getInstalledAddons().any { it.enabled }) {
            list.add(
                SearchSourceDescriptor(
                    sourceId = "stremio",
                    label = "Addons",
                    timeoutMs = 11_000L,
                    block = { q -> StremioAddonManager.searchEnabledAddons(q) },
                )
            )
        }
        if (includeAllIfDisabled || LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX)) {
            list.add(
                SearchSourceDescriptor(
                    sourceId = "moviebox",
                    label = "MovieBox",
                    timeoutMs = 9_500L,
                    block = { q -> MovieBoxDramachiClient.searchMovieBox(q) },
                )
            )
        }
        if (includeAllIfDisabled || LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_DRAMACHI)) {
            list.add(
                SearchSourceDescriptor(
                    sourceId = "dramachi",
                    label = "Dramachi",
                    timeoutMs = 9_500L,
                    block = { q -> MovieBoxDramachiClient.searchDramachi(q) },
                )
            )
        }
        if (includeAllIfDisabled || LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_4KHDHUB)) {
            list.add(
                SearchSourceDescriptor(
                    sourceId = "4khdhub",
                    label = "4KHDHub",
                    timeoutMs = 9_500L,
                    block = { q -> FourKhdHubClient.search(q) },
                )
            )
        }
        return list
    }

    private suspend fun executeSingleSearchSource(
        descriptor: SearchSourceDescriptor,
        query: String,
        onSourceStatus: suspend (SearchSourceStatus) -> Unit,
    ): List<Meta> {
        return try {
            val raw = withTimeout(descriptor.timeoutMs) {
                descriptor.block(query)
            }
            val deduped = raw.distinctBy { searchMetaKey(it) }
            onSourceStatus(
                SearchSourceStatus(
                    sourceId = descriptor.sourceId,
                    label = descriptor.label,
                    state = if (deduped.isNotEmpty()) SearchSourceState.OK else SearchSourceState.EMPTY,
                    count = deduped.size,
                )
            )
            deduped
        } catch (_: TimeoutCancellationException) {
            onSourceStatus(
                SearchSourceStatus(
                    sourceId = descriptor.sourceId,
                    label = descriptor.label,
                    state = SearchSourceState.TIMED_OUT,
                    count = 0,
                    error = "Timed out",
                )
            )
            emptyList()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            onSourceStatus(
                SearchSourceStatus(
                    sourceId = descriptor.sourceId,
                    label = descriptor.label,
                    state = SearchSourceState.ERROR,
                    count = 0,
                    error = ApiErrorParser.format(e, null),
                )
            )
            emptyList()
        }
    }

    private fun searchMetaKey(meta: Meta): String =
        meta.imdbId?.takeIf { it.isNotBlank() }
            ?: meta.id.ifBlank { "${meta.type}:${meta.displayTitle.lowercase()}" }

    private suspend inline fun <T> cancellableOrDefault(defaultValue: T, block: () -> T): T {
        return try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            defaultValue
        }
    }

    open suspend fun fetchMeta(type: String, id: String): Meta =
        fetchMetaProgressive(type = type, id = id, forceRefresh = false, onPartial = {})

    /**
     * Progressive meta resolution backed by Room `http_cache` (`META` 12h fresh / 30d stale).
     * Emits the first useful partial response immediately via [onPartial] and upgrades as slower
     * Stremio/Cinemeta addons complete, caching the merged result per series/movie ID.
     */
    open suspend fun fetchMetaProgressive(
        type: String,
        id: String,
        forceRefresh: Boolean = false,
        onPartial: suspend (Meta) -> Unit,
    ): Meta {
        val metaCacheKey = "merged_meta_v2|$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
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

        val previewFallback = recentPreviewMetas[id] ?: recentPreviewMetas[id.substringBefore(":")]

        if (cached != null) {
            val cachedNorm = normalizeMetaSeasons(mergeWithFallbackMeta(cached.value, previewFallback))
            onPartial(cachedNorm)
            if (!cached.isStale) {
                return cachedNorm
            }
        }

        if (DirectSiteScrapers.isCustomScrapedId(id)) {
            val direct = runCatching { DirectSiteScrapers.getCustomMeta(id) }.getOrNull()
            if (direct != null) {
                val mergedDirect = normalizeMetaSeasons(mergeWithFallbackMeta(direct, previewFallback))
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, mergedDirect, metaTtl, addonId = "cs-direct")
                onPartial(mergedDirect)
                return mergedDirect
            }
            if (cached != null) return normalizeMetaSeasons(mergeWithFallbackMeta(cached.value, previewFallback))
        }
        if (id.startsWith("mb:")) {
            val mb = runCatching { MovieBoxDramachiClient.getMovieBoxMeta(id) }.getOrNull()
            if (mb != null) {
                val norm = normalizeMetaSeasons(mergeWithFallbackMeta(mb, previewFallback))
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, norm, metaTtl, addonId = "moviebox")
                onPartial(norm)
                return norm
            }
            if (cached != null) return normalizeMetaSeasons(mergeWithFallbackMeta(cached.value, previewFallback))
        }
        if (id.startsWith("dr:")) {
            val dr = runCatching { MovieBoxDramachiClient.getDramachiMeta(id) }.getOrNull()
            if (dr != null) {
                val norm = normalizeMetaSeasons(mergeWithFallbackMeta(dr, previewFallback))
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, norm, metaTtl, addonId = "dramachi")
                onPartial(norm)
                return norm
            }
            if (cached != null) return normalizeMetaSeasons(mergeWithFallbackMeta(cached.value, previewFallback))
        }
        if (id.startsWith("4khd:")) {
            val fkh = runCatching { FourKhdHubClient.getMeta(id) }.getOrNull()
            if (fkh != null) {
                val norm = normalizeMetaSeasons(mergeWithFallbackMeta(fkh, previewFallback))
                HttpCacheRepository.putCachedObject(metaCacheKey, CacheKind.META, norm, metaTtl, addonId = "4khdhub")
                onPartial(norm)
                return norm
            }
            if (cached != null) return normalizeMetaSeasons(mergeWithFallbackMeta(cached.value, previewFallback))
        }

        val mergeMutex = Mutex()
        var latestAdMeta: Meta? = null
        var lastEmittedMeta: Meta? = cached?.let { normalizeMetaSeasons(mergeWithFallbackMeta(it.value, previewFallback)) }

        suspend fun emitAddonIfReady() {
            val snapshot = mergeMutex.withLock {
                val current = latestAdMeta ?: return@withLock null
                val withFallback = mergeWithFallbackMeta(current, previewFallback)
                val norm = normalizeMetaSeasons(withFallback)
                lastEmittedMeta = norm
                norm
            }
            if (snapshot != null) {
                onPartial(snapshot)
            }
        }

        var merged = coroutineScope {
            runCatching {
                StremioAddonManager.fetchMetaProgressive(type, id, forceRefresh = forceRefresh) { partialAd ->
                    mergeMutex.withLock { latestAdMeta = partialAd }
                    emitAddonIfReady()
                }
            }.getOrNull()?.let { finalAd ->
                mergeMutex.withLock { latestAdMeta = finalAd }
                emitAddonIfReady()
            }
            mergeMutex.withLock { latestAdMeta }
        }

        // Enrich with Cinemeta if ID wasn't tt... (or addon response was sparse) using IMDb ID or title search
        val currentMerged = merged
        val isSeriesType = (currentMerged?.type ?: type).let {
            it.equals("series", ignoreCase = true) || it.equals("tv", ignoreCase = true)
        }
        val imdbCandidate = (currentMerged?.imdbId ?: previewFallback?.imdbId)
            ?.substringBefore(":")
            ?.trim()
            ?.takeIf { it.startsWith("tt", ignoreCase = true) }
        val distinctSeasonsCount = currentMerged?.safeVideos.orEmpty()
            .mapNotNull { it.season }
            .filter { it > 0 }
            .distinct()
            .size

        if (imdbCandidate != null &&
            (currentMerged == null || (isSeriesType && distinctSeasonsCount <= 1 && !imdbCandidate.equals(id.substringBefore(":"), ignoreCase = true)))
        ) {
            val imdbAddonMeta = runCatching {
                StremioAddonManager.fetchCinemetaMetaDirect(if (isSeriesType) "series" else type, imdbCandidate, forceRefresh = forceRefresh)
                    ?: StremioAddonManager.fetchMetaFromAddons(if (isSeriesType) "series" else type, imdbCandidate)
            }.getOrNull()
            if (imdbAddonMeta != null) {
                merged = if (currentMerged != null) mergeTwoMetas(currentMerged, imdbAddonMeta) else imdbAddonMeta
            }
        }

        val postImdb = merged
        val needsTitleEnrichment = postImdb == null ||
            postImdb.validTitleOrNull == null ||
            postImdb.bestPoster == null ||
            postImdb.safeCast.isEmpty() ||
            (isSeriesType && postImdb.safeVideos.isEmpty())
        val fallbackTitle = postImdb?.validTitleOrNull ?: previewFallback?.validTitleOrNull
        if (needsTitleEnrichment && fallbackTitle != null) {
            val searchHits = runCatching {
                withTimeoutOrNull(4_000L) { StremioAddonManager.searchCinemeta(fallbackTitle) }
            }.getOrNull().orEmpty()
            val normQuery = fallbackTitle.lowercase().replace(Regex("[^a-z0-9]"), "")
            val bestHit = searchHits.firstOrNull { hit ->
                hit.id.startsWith("tt", ignoreCase = true) &&
                    hit.displayTitle.lowercase().replace(Regex("[^a-z0-9]"), "") == normQuery
            } ?: searchHits.firstOrNull { hit ->
                hit.id.startsWith("tt", ignoreCase = true)
            }
            if (bestHit != null) {
                val cmMeta = runCatching {
                    StremioAddonManager.fetchCinemetaMetaDirect(
                        type = bestHit.type.ifBlank { type },
                        id = bestHit.id.substringBefore(":"),
                        forceRefresh = forceRefresh,
                    )
                }.getOrNull() ?: bestHit
                merged = if (postImdb != null) mergeTwoMetas(postImdb, cmMeta) else cmMeta
            }
        }

        val resolved = merged?.let { normalizeMetaSeasons(mergeWithFallbackMeta(it, previewFallback)) }
        if (resolved != null) {
            recentPreviewMetas[id] = resolved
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

        // Offline/failure fallback if an expired cached copy or catalog preview exists
        if (cached != null) {
            AppLogger.cacheWarn("META offline/stale fallback id=$id")
            return normalizeMetaSeasons(mergeWithFallbackMeta(cached.value, previewFallback))
        }
        lastEmittedMeta?.let { return it }
        previewFallback?.let { return normalizeMetaSeasons(it) }

        throw IllegalStateException("Metadata not found for \"$id\".")
    }

    open suspend fun prefetchMeta(type: String, id: String) {
        if (id.isBlank() || DirectSiteScrapers.isCustomScrapedId(id)) return
        val metaCacheKey = "merged_meta_v2|$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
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

    private fun mergeWithFallbackMeta(primary: Meta, fallback: Meta?): Meta {
        if (fallback == null) return primary.withNormalizedFallbackFields()
        return mergeTwoMetas(primary.withNormalizedFallbackFields(), fallback.withNormalizedFallbackFields())
    }

    private fun mergeTwoMetas(primary: Meta, secondary: Meta): Meta {
        val normPrimary = primary.withNormalizedFallbackFields()
        val normSecondary = secondary.withNormalizedFallbackFields()
        val primaryVideos = if (normPrimary.safeVideos.size >= normSecondary.safeVideos.size) normPrimary.safeVideos else normSecondary.safeVideos
        val secondaryVideos = if (normPrimary.safeVideos.size >= normSecondary.safeVideos.size) normSecondary.safeVideos else normPrimary.safeVideos
        val resolvedTitle = normPrimary.validTitleOrNull ?: normSecondary.validTitleOrNull
        val resolvedPoster = normPrimary.bestPoster ?: normSecondary.bestPoster
        val resolvedBackdrop = normPrimary.bestBackdrop ?: normSecondary.bestBackdrop
        return normPrimary.copy(
            tmdbId = normPrimary.tmdbId ?: normSecondary.tmdbId,
            imdbId = normPrimary.imdbId?.takeIf { it.isNotBlank() } ?: normSecondary.imdbId,
            name = resolvedTitle ?: normPrimary.name,
            title = normPrimary.title?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }
                ?: resolvedTitle
                ?: normPrimary.title,
            poster = resolvedPoster ?: normPrimary.poster,
            background = resolvedBackdrop ?: normPrimary.background,
            description = normPrimary.description?.takeIf { it.isNotBlank() } ?: normSecondary.description,
            cast = mergeCastLists(normPrimary.safeCast, normSecondary.safeCast),
            genres = normPrimary.safeGenres.ifEmpty { normSecondary.safeGenres },
            director = normPrimary.safeDirector.ifEmpty { normSecondary.safeDirector },
            seasons = (normPrimary.safeSeasons + normSecondary.safeSeasons)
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
            trailers = (normPrimary.safeTrailers + normSecondary.safeTrailers)
                .distinctBy { it.source?.trim().orEmpty() }
                .filter { !it.source.isNullOrBlank() },
        )
    }

    private fun normalizeMetaSeasons(meta: Meta): Meta = normalizeMetaSeasonsModel(meta)

    open suspend fun fetchSimilar(type: String, id: String): List<Meta> {
        if (DirectSiteScrapers.isCustomScrapedId(id) || id.startsWith("mb:") || id.startsWith("dr:")) {
            return emptyList()
        }
        val cleanBaseId = id.substringBefore(":")
        val snapRows = runCatching { getCachedHomeSnapshot(allowStale = true)?.value?.homeRows }.getOrNull().orEmpty()
        val refGenres = recentPreviewMetas[id]?.safeGenres
            ?: recentPreviewMetas[cleanBaseId]?.safeGenres
            ?: emptyList()
        val pool = snapRows
            .filterNot { it.isAdult }
            .filter { it.type.equals(type, ignoreCase = true) || type.equals("tv", ignoreCase = true) }
            .flatMap { it.safeItems }
            .ifEmpty {
                withTimeoutOrNull(4_000L) {
                    runCatching {
                        val cmType = if (type.equals("series", true) || type.equals("tv", true)) "series" else "movie"
                        StremioAddonManager.fetchCatalog("cinemeta", cmType, "top")
                    }.getOrDefault(emptyList())
                }.orEmpty()
            }
        val filtered = pool
            .filter { item ->
                val itemBase = item.id.substringBefore(":")
                !item.id.equals(id, ignoreCase = true) && !itemBase.equals(cleanBaseId, ignoreCase = true)
            }
            .distinctBy { searchMetaKey(it) }
        val genreSorted = if (refGenres.isNotEmpty()) {
            filtered.sortedByDescending { item ->
                item.safeGenres.count { g -> refGenres.any { r -> r.equals(g, ignoreCase = true) } }
            }
        } else filtered
        return genreSorted.take(12)
    }

    open suspend fun fetchAzNudeDetail(id: String): AzNudePageDetail? =
        DirectSiteScrapers.scrapeAzNudeDetail(id)

    open suspend fun resolveAzNudeClipStreams(clipPageUrl: String): List<Stream> =
        DirectSiteScrapers.getCustomStreams(DirectSiteScrapers.encodeAzNudeId(clipPageUrl))
            .filter { StreamUrlResolver.isValidPlayableStream(it) }

    open suspend fun enrichCastPhotos(
        cast: List<CastMember>,
        imdbId: String? = null,
        isSeries: Boolean = false,
    ): List<CastMember> = supervisorScope {
        if (cast.isEmpty() || cast.none { it.bestPhoto.isNullOrBlank() }) return@supervisorScope cast

        val cleanImdb = imdbId?.trim()?.takeIf { it.matches(Regex("^tt\\d+$", RegexOption.IGNORE_CASE)) }
        if (isSeries && cleanImdb != null) {
            val tvMap = fetchTvMazeCastPhotos(cleanImdb)
            for ((k, url) in tvMap) {
                if (url.isNotBlank() && personPhotoCache[k].isNullOrBlank()) {
                    personPhotoCache[k] = url
                }
            }
        }

        val semaphore = Semaphore(3)
        val missingNames = cast
            .asSequence()
            .filter { it.name.isNotBlank() && it.bestPhoto.isNullOrBlank() }
            .map { it.name.trim() }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .filter { !personPhotoCache.containsKey(it.lowercase(Locale.ROOT)) }
            .take(12)
            .toList()

        if (missingNames.isNotEmpty()) {
            missingNames.map { actorName ->
                async {
                    semaphore.withPermit {
                        withTimeoutOrNull(4_000L) {
                            lookupImdbPersonPhoto(actorName)
                        }
                    }
                }
            }.awaitAll()
        }

        cast.map { member ->
            val existing = member.bestPhoto
            if (!existing.isNullOrBlank()) {
                if (existing == member.photo) member else member.copy(photo = existing)
            } else {
                val cached = personPhotoCache[member.name.trim().lowercase(Locale.ROOT)]?.takeIf { it.isNotBlank() }
                if (cached != null) member.copy(photo = cached) else member
            }
        }
    }

    private suspend fun fetchTvMazeCastPhotos(imdbId: String): Map<String, String> {
        val key = imdbId.lowercase(Locale.ROOT)
        tvmazeCastCache[key]?.let { return it }
        val resolved = cancellableOrDefault(emptyMap()) {
            withTimeoutOrNull(4_000L) {
                val lookupBody = HttpClients.getString("https://api.tvmaze.com/lookup/shows?imdb=$key")
                    ?: return@withTimeoutOrNull emptyMap()
                val showId = JsonParser.parseString(lookupBody).asJsonObject.get("id")?.asInt
                    ?: return@withTimeoutOrNull emptyMap()
                val castBody = HttpClients.getString("https://api.tvmaze.com/shows/$showId/cast")
                    ?: return@withTimeoutOrNull emptyMap()
                val arr = JsonParser.parseString(castBody).asJsonArray
                val map = HashMap<String, String>(arr.size())
                for (el in arr) {
                    if (!el.isJsonObject) continue
                    val person = el.asJsonObject.get("person")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val name = person.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: continue
                    val imageObj = person.get("image")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val rawUrl = imageObj.get("medium")?.takeIf { it.isJsonPrimitive }?.asString
                        ?: imageObj.get("original")?.takeIf { it.isJsonPrimitive }?.asString
                    val cleanUrl = MediaImageUrl.normalizeCastPhoto(rawUrl) ?: continue
                    map.putIfAbsent(name.lowercase(Locale.ROOT), cleanUrl)
                }
                map
            }.orEmpty()
        }
        if (tvmazeCastCache.size > 128) tvmazeCastCache.clear()
        tvmazeCastCache[key] = resolved
        return resolved
    }

    private suspend fun lookupImdbPersonPhoto(name: String): String? {
        val clean = name.trim()
        if (clean.length < 2) return null
        val key = clean.lowercase(Locale.ROOT)
        personPhotoCache[key]?.let { cached -> return cached.takeIf { it.isNotBlank() } }

        val firstChar = key.firstOrNull { it in 'a'..'z' || it in '0'..'9' } ?: '_'
        val slug = URLEncoder.encode(key.replace(Regex("\\s+"), "_"), StandardCharsets.UTF_8.name())
        val url = "https://v3.sg.media-imdb.com/suggestion/$firstChar/$slug.json"
        val found = cancellableOrDefault(null) {
            val body = HttpClients.getString(url) ?: return@cancellableOrDefault null
            val root = JsonParser.parseString(body).asJsonObject
            val arr = root.get("d")?.takeIf { it.isJsonArray }?.asJsonArray ?: return@cancellableOrDefault null
            for (el in arr) {
                if (!el.isJsonObject) continue
                val obj = el.asJsonObject
                val id = obj.get("id")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                if (!id.startsWith("nm", ignoreCase = true)) continue
                val label = obj.get("l")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                if (!label.equals(clean, ignoreCase = true)) continue
                val imgObj = obj.get("i")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val rawImg = imgObj.get("imageUrl")?.takeIf { it.isJsonPrimitive }?.asString
                val resized = MediaImageUrl.resizeImdbImageUrl(rawImg, 240)
                if (!resized.isNullOrBlank()) return@cancellableOrDefault resized
            }
            null
        }
        if (personPhotoCache.size > 512) personPhotoCache.clear()
        personPhotoCache[key] = found.orEmpty()
        return found
    }

    open suspend fun fetchPersonCredits(nameOrId: String): PersonCreditsResponse {
        val cleanName = nameOrId.trim()
        if (cleanName.isBlank()) return PersonCreditsResponse()
        val snapItems = cancellableOrDefault(emptyList()) {
            getCachedHomeSnapshot(allowStale = true)?.value?.homeRows.orEmpty()
        }
            .filterNot { it.isAdult }
            .flatMap { it.safeItems }
        val localHits = (PrefsStore.watchlist.value + snapItems)
            .filter { meta ->
                meta.safeCast.any { it.name.contains(cleanName, ignoreCase = true) } ||
                    meta.safeDirector.any { it.contains(cleanName, ignoreCase = true) } ||
                    meta.displayTitle.contains(cleanName, ignoreCase = true)
            }
            .distinctBy { searchMetaKey(it) }
            .take(16)
        val remoteHits = if (localHits.size < 6) {
            withTimeoutOrNull(4_000L) {
                cancellableOrDefault(emptyList()) { StremioAddonManager.searchCinemeta(cleanName) }
            }.orEmpty()
        } else emptyList()
        val resolvedPhoto = personPhotoCache[cleanName.lowercase(Locale.ROOT)]?.takeIf { it.isNotBlank() }
            ?: withTimeoutOrNull(3_000L) { lookupImdbPersonPhoto(cleanName) }
        val credits = (localHits + remoteHits)
            .distinctBy { searchMetaKey(it) }
            .take(20)
        return PersonCreditsResponse(
            person = com.sakib.mymoviehouse.data.model.PersonInfo(name = cleanName, photo = resolvedPhoto),
            cast = credits,
        )
    }

    open suspend fun fetchSeasonEpisodes(id: String, seasonNumber: Int, imdbId: String? = null): List<Episode> =
        fetchSeasonEpisodesInternal(id = id, seasonNumber = seasonNumber, imdbId = imdbId, forceRefresh = false)

    open suspend fun refreshSeasonEpisodes(id: String, seasonNumber: Int, imdbId: String? = null): List<Episode> =
        fetchSeasonEpisodesInternal(id = id, seasonNumber = seasonNumber, imdbId = imdbId, forceRefresh = true)

    private suspend fun fetchSeasonEpisodesInternal(
        id: String,
        seasonNumber: Int,
        imdbId: String?,
        forceRefresh: Boolean,
    ): List<Episode> {
        val epCacheKey = "episodes_v2|$id|$seasonNumber|${imdbId.orEmpty()}|${LocalSourcesStore.computeSourcesSignature()}"
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<Episode>>(
            key = epCacheKey,
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "episodes",
            forceRefresh = forceRefresh,
            timeoutMs = 20_000L,
            fetcher = { _ ->
                val resolved = fetchSeasonEpisodesFromSources(id, seasonNumber, imdbId, forceRefresh = forceRefresh)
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
        forceRefresh: Boolean = false,
    ): List<Episode>? = coroutineScope {
        val baseId = when {
            id.startsWith("tt", ignoreCase = true) -> id.substringBefore(":")
            id.count { it == ':' } >= 2 -> id.split(":").take(2).joinToString(":")
            else -> id
        }
        if (id.startsWith("mb:") || id.startsWith("dr:")) {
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
        val ttIds = candidateIds
            .map { it.substringBefore(":").trim() }
            .filter { it.startsWith("tt", ignoreCase = true) }
            .distinctBy { it.lowercase() }

        fun mapVideosToEpisodes(meta: Meta, fallbackBase: String): List<Episode> {
            val validIds = buildList {
                addAll(candidateIds)
                add(meta.id.substringBefore(":"))
                if (meta.id.contains(':')) add(meta.id.split(":").take(2).joinToString(":"))
                meta.imdbId?.takeIf { it.isNotBlank() }?.let { add(it.substringBefore(":")) }
                meta.tmdbId?.let { add("tmdb:$it") }
            }.filter { it.isNotBlank() }.distinct()
            val streamIdBase = meta.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
                ?: ttIds.firstOrNull()
                ?: fallbackBase
            return meta.safeVideos
                .filter { (it.season ?: 1) == seasonNumber }
                .filter { videoBelongsToSeries(it.id, validIds) }
                .mapIndexed { idx, v ->
                    val epNum = v.episode
                        ?: v.number
                        ?: v.id?.substringAfterLast(':')?.toIntOrNull()
                        ?: (idx + 1)
                    Episode(
                        id = v.id?.takeIf { it.isNotBlank() } ?: "$streamIdBase:$seasonNumber:$epNum",
                        episodeNumber = epNum,
                        seasonNumber = v.season ?: seasonNumber,
                        name = v.title?.takeIf { it.isNotBlank() }
                            ?: v.name?.takeIf { it.isNotBlank() }
                            ?: "Episode $epNum",
                        overview = v.overview ?: "",
                        stillPath = v.thumbnail ?: meta.bestPoster,
                        airDate = v.released?.take(10) ?: "",
                    )
                }
                .distinctBy { it.episodeNumber }
                .sortedBy { it.episodeNumber }
        }

        // Parallelize direct Cinemeta meta + Stremio/Nuvio addons (no TMDB fallback)
        val cinemetaTasks = ttIds.map { ttId ->
            async {
                val cmMeta = runCatching {
                    StremioAddonManager.fetchCinemetaMetaDirect("series", ttId, forceRefresh = forceRefresh)
                }.getOrNull() ?: return@async emptyList()
                mapVideosToEpisodes(cmMeta, ttId)
            }
        }
        val addonTasks = candidateIds.map { candidate ->
            async {
                val addonMeta = runCatching {
                    StremioAddonManager.fetchMetaFromAddons("series", candidate, forceRefresh = forceRefresh)
                }.getOrNull() ?: return@async emptyList()
                val directEps = mapVideosToEpisodes(addonMeta, candidate)
                if (directEps.isNotEmpty()) return@async directEps
                val discoveredImdb = addonMeta.imdbId?.substringBefore(":")?.trim()
                    ?.takeIf { it.startsWith("tt", ignoreCase = true) && ttIds.none { t -> t.equals(it, ignoreCase = true) } }
                if (discoveredImdb != null) {
                    val cmMeta = runCatching {
                        StremioAddonManager.fetchCinemetaMetaDirect("series", discoveredImdb, forceRefresh = forceRefresh)
                    }.getOrNull()
                    if (cmMeta != null) {
                        val cmEps = mapVideosToEpisodes(cmMeta, discoveredImdb)
                        if (cmEps.isNotEmpty()) return@async cmEps
                    }
                }
                emptyList()
            }
        }

        val cinemetaEps = cinemetaTasks.awaitAll().firstOrNull { it.isNotEmpty() }
        if (cinemetaEps != null) return@coroutineScope cinemetaEps
        val allAddonEps = addonTasks.awaitAll().firstOrNull { it.isNotEmpty() }
        if (allAddonEps != null) return@coroutineScope allAddonEps

        // Fallback when ID wasn't an IMDb tt... ID (e.g. CyberFlix/CloudStream):
        // resolve Meta -> IMDb ID -> Cinemeta -> title search -> CloudStream (.cs3) episode list.
        val resolvedMeta = runCatching { withTimeoutOrNull(5_000L) { fetchMeta("series", id) } }.getOrNull()
            ?: recentPreviewMetas[id]
            ?: recentPreviewMetas[baseId]
        val resolvedImdb = resolvedMeta?.imdbId?.substringBefore(":")?.trim()
            ?.takeIf { it.startsWith("tt", ignoreCase = true) }
        if (resolvedImdb != null) {
            val cmMeta = runCatching {
                StremioAddonManager.fetchCinemetaMetaDirect("series", resolvedImdb, forceRefresh = forceRefresh)
            }.getOrNull()
            if (cmMeta != null) {
                val cmEps = mapVideosToEpisodes(cmMeta, resolvedImdb)
                if (cmEps.isNotEmpty()) return@coroutineScope cmEps
            }
        }
        val titleQuery = resolvedMeta?.validTitleOrNull
        if (titleQuery != null) {
            val searchHits = runCatching {
                withTimeoutOrNull(4_500L) { StremioAddonManager.searchCinemeta(titleQuery) }
            }.getOrNull().orEmpty()
            val normQuery = titleQuery.lowercase().replace(Regex("[^a-z0-9]"), "")
            val bestHit = searchHits.firstOrNull { hit ->
                (hit.type.equals("series", ignoreCase = true) || hit.type.equals("tv", ignoreCase = true)) &&
                    hit.id.startsWith("tt", ignoreCase = true) &&
                    hit.displayTitle.lowercase().replace(Regex("[^a-z0-9]"), "") == normQuery
            } ?: searchHits.firstOrNull { hit ->
                (hit.type.equals("series", ignoreCase = true) || hit.type.equals("tv", ignoreCase = true)) &&
                    hit.id.startsWith("tt", ignoreCase = true)
            }
            if (bestHit != null) {
                val cmMeta = runCatching {
                    StremioAddonManager.fetchCinemetaMetaDirect("series", bestHit.id.substringBefore(":"), forceRefresh = forceRefresh)
                }.getOrNull()
                if (cmMeta != null) {
                    val cmEps = mapVideosToEpisodes(cmMeta, bestHit.id.substringBefore(":"))
                    if (cmEps.isNotEmpty()) return@coroutineScope cmEps
                }
            }
            if (LocalSourcesStore.isCloudStreamMasterEnabled()) {
                val csEps = runCatching {
                    withTimeoutOrNull(5_000L) {
                        CloudstreamPluginLoader.fetchEpisodesForTitle(titleQuery, seasonNumber, baseId)
                    }
                }.getOrNull().orEmpty()
                if (csEps.isNotEmpty()) return@coroutineScope csEps
            }
        }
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
    ): List<Stream> = supervisorScope {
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
            return@supervisorScope inspectable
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

        val isAdultItem = resolvedMeta?.safeGenres?.any { g ->
            g.equals("Adult", ignoreCase = true) ||
                g.equals("18+", ignoreCase = true) ||
                g.equals("NSFW", ignoreCase = true) ||
                g.equals("Erotic", ignoreCase = true) ||
                g.equals("JAV", ignoreCase = true)
        } == true

        val ftpServers = LocalSourcesStore.getFtpServers()
        val embyServers = if (!isAdultItem && LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_EMBY_SERVERS)) {
            LocalSourcesStore.getEmbyServers()
        } else emptyList()
        val useBdix = !isAdultItem && LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_BDIX_FTP)
        val useCustomFtp = !isAdultItem && LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_CUSTOM_FTP)
        val useMovieBox = !isAdultItem && (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX) || id.startsWith("mb:"))
        val useDramachi = !isAdultItem && (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_DRAMACHI) || id.startsWith("dr:"))
        val use4kHdHub = !isAdultItem && (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_4KHDHUB) || id.startsWith("4khd:"))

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
                    allowAdultAddons = isAdultItem,
                    allowNonAdultAddons = !isAdultItem,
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

        val fourKDeferred = async {
            if (!use4kHdHub || title.isNullOrBlank()) emptyList()
            else fetchCachedSourceStreams(
                id = "4khdhub-direct",
                name = "4KHDHub",
                cacheKey = "streams|4khdhub-direct|$type|$stremioTargetId",
                forceRefresh = forceRefresh,
                isPrefetch = isPrefetch,
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                FourKhdHubClient.getStreams(
                    title = title,
                    year = year,
                    type = if (isSeries) "series" else "movie",
                    season = season,
                    episode = episode,
                    explicitId = id.takeIf { it.startsWith("4khd:") },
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
                            notWebReady = p.preferMpv,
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
            val hasAnyEnabledCsPlugins = repos.any { r -> r.enabled && r.plugins.any { p -> p.enabled } }
            val hasLoadedPlugins = CloudstreamPluginLoader.getLoadedPluginKeys().isNotEmpty()
            if (title.isNullOrBlank() || !csEnabled || (!hasAnyEnabledCsPlugins && !hasLoadedPlugins)) {
                emptyList()
            } else fetchCachedSourceStreams(
                id = "cs3-dex",
                name = "CloudStream (.cs3)",
                cacheKey = "streams|cs3-dex|$type|$stremioTargetId",
                forceRefresh = forceRefresh,
                isPrefetch = isPrefetch,
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                CloudstreamPluginLoader.ensureEnabledPluginsLoaded(repos)
                CloudstreamPluginLoader.queryLoadedPlugins(
                    title = title,
                    isSeries = isSeries,
                    season = season.coerceAtLeast(1),
                    episode = episode.coerceAtLeast(1),
                )
            }
        }

        val merged = (runCatching { ftpDeferred.await() }.getOrDefault(emptyList()) +
            runCatching { embyBdixDeferred.await() }.getOrDefault(emptyList()) +
            runCatching { movieBoxDeferred.await() }.getOrDefault(emptyList()) +
            runCatching { dramachiDeferred.await() }.getOrDefault(emptyList()) +
            runCatching { fourKDeferred.await() }.getOrDefault(emptyList()) +
            runCatching { cs3Deferred.await() }.getOrDefault(emptyList()) +
            runCatching { stremioDeferred.await() }.getOrDefault(emptyList()))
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
            "4khdhub-direct" -> if (title.isBlank()) emptyList() else fetchCachedSourceStreams(
                id = "4khdhub-direct",
                name = "4KHDHub",
                cacheKey = "streams|4khdhub-direct|$type|$stremioTargetId",
                forceRefresh = true,
                isPrefetch = false,
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                FourKhdHubClient.getStreams(
                    title = title,
                    year = year,
                    type = if (isSeries) "series" else "movie",
                    season = season,
                    episode = episode,
                    explicitId = id.takeIf { it.startsWith("4khd:") },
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
                            notWebReady = p.preferMpv,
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
                timeoutMs = 15_000L,
                onAddonStatus = onAddonStatus,
                onStreamsBatch = onStreamsBatch,
            ) {
                CloudstreamPluginLoader.ensureEnabledPluginsLoaded(LocalSourcesStore.getCloudStreamRepos())
                CloudstreamPluginLoader.queryLoadedPlugins(
                    title = title,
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
        } catch (ce: CancellationException) {
            throw ce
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
            Triple(LocalSourcesStore.PROVIDER_4KHDHUB, "4KHDHub + HubCloud", "Direct 4K UHD/HEVC movies, series & Pixeldrain/FSL mirrors"),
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

    suspend fun loadCs3Plugin(plugin: CloudStreamPlugin, forceUpdate: Boolean = false): LoadedCs3PluginInfo =
        CloudstreamPluginLoader.downloadAndLoadPlugin(plugin, forceUpdate = forceUpdate)

    fun unloadCs3Plugin(pluginKey: String) =
        CloudstreamPluginLoader.unloadPlugin(pluginKey)

    fun getLoadedCs3Keys(): Set<String> =
        CloudstreamPluginLoader.getLoadedPluginKeys()

    fun getInstalledCs3Versions(): Map<String, Int> =
        CloudstreamPluginLoader.getInstalledVersions()

    fun getOutdatedCs3Keys(repos: List<CloudStreamRepo>): Set<String> =
        CloudstreamPluginLoader.getOutdatedPluginKeys(repos)

    fun getVotedCs3UrlsForRepos(repos: List<CloudStreamRepo>): Set<String> =
        repos.asSequence()
            .flatMap { it.plugins.asSequence() }
            .mapNotNull { it.url?.takeIf { u -> u.startsWith("http", ignoreCase = true) } }
            .filter { CloudStreamVotingApi.hasVoted(it) }
            .toSet()

    fun isJsDelivrMirrorEnabled(): Boolean =
        LocalSourcesStore.isJsDelivrMirrorEnabled()

    fun setJsDelivrMirrorEnabled(enabled: Boolean) =
        LocalSourcesStore.setJsDelivrMirrorEnabled(enabled)

    suspend fun updateAllOutdatedCs3(): Cs3BatchResult =
        CloudstreamPluginLoader.updateOutdatedPlugins(LocalSourcesStore.getCloudStreamRepos())

    suspend fun downloadMissingCs3InRepo(repoId: String): Cs3BatchResult {
        val repo = LocalSourcesStore.getCloudStreamRepos().firstOrNull { it.id == repoId }
            ?: return Cs3BatchResult(succeeded = 0, failed = 0, errors = listOf("Repository not found"))
        return CloudstreamPluginLoader.downloadMissingPluginsInRepo(repo)
    }

    suspend fun importLocalCs3(context: Context, uri: Uri): LoadedCs3PluginInfo =
        CloudstreamPluginLoader.importLocalCs3(context, uri)

    fun clearCs3OatCache(context: Context): Int =
        CloudstreamPluginLoader.clearAllOatAndDexCache(context)

    suspend fun loadVotesForRepo(repo: CloudStreamRepo): Map<String, Int> {
        val urls = repo.plugins
            .mapNotNull { it.url?.takeIf { u -> u.startsWith("http", ignoreCase = true) } }
            .distinct()
        return CloudStreamVotingApi.fetchVotesFor(urls)
    }

    suspend fun voteForCs3Plugin(plugin: CloudStreamPlugin): Cs3VoteResult {
        val url = plugin.url?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: return Cs3VoteResult(false, 0, "Only remote repository extensions support community voting.")
        val isInstalled = CloudstreamPluginLoader.isPluginLoadedOrInstalled(plugin)
        return CloudStreamVotingApi.vote(url, isPluginInstalled = isInstalled)
    }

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

    suspend fun refreshCloudStreamRepos(): CloudStreamReposResponse {
        val refreshed = cloudStreamClient.refreshRepos(LocalSourcesStore.getCloudStreamRepos())
        return CloudStreamReposResponse(
            repos = refreshed,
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
        val existing = LocalSourcesStore.getCloudStreamRepos()
        val removedRepo = existing.firstOrNull { it.id == id }
        val updated = existing.filterNot { it.id == id }
        LocalSourcesStore.saveCloudStreamRepos(updated)
        if (removedRepo != null) {
            CloudstreamPluginLoader.unloadPluginsForRepo(removedRepo, updated)
        }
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
    val normMeta = meta.withNormalizedFallbackFields()
    val videos = normMeta.safeVideos
    val existingSeasons = normMeta.safeSeasons
    if (videos.isEmpty()) {
        if (existingSeasons.isEmpty()) return normMeta
        val sortedExisting = existingSeasons
            .filter { it.seasonNumber > 0 || it.episodeCount > 0 || !it.name.isNullOrBlank() }
            .distinctBy { it.seasonNumber }
            .sortedWith(compareBy<Season> { if (it.seasonNumber > 0) 0 else 1 }.thenBy { it.seasonNumber })
        return normMeta.copy(seasons = sortedExisting)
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
                ?: normMeta.bestPoster,
            airDate = existing?.airDate?.takeIf { it.isNotBlank() }
                ?: eps.firstOrNull { !it.released.isNullOrBlank() }?.released?.take(10),
        )
    }.sortedWith(compareBy<Season> { if (it.seasonNumber > 0) 0 else 1 }.thenBy { it.seasonNumber })

    val positiveSeasonCount = mergedSeasons.count { it.seasonNumber > 0 }
    return normMeta.copy(
        seasons = mergedSeasons,
        totalSeasons = if (positiveSeasonCount > 0) positiveSeasonCount else mergedSeasons.size,
        totalEpisodes = maxOf(normMeta.totalEpisodes ?: 0, videos.size),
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
    // Strictly reject if video belongs to a DIFFERENT IMDb tt-series ID
    if (prefix.startsWith("tt", ignoreCase = true)) {
        val validTtIds = candidateBaseIds
            .map { it.substringBefore(':') }
            .filter { it.startsWith("tt", ignoreCase = true) }
        if (validTtIds.isNotEmpty() && validTtIds.none { it.equals(prefix, ignoreCase = true) }) {
            return false
        }
    }
    return true
}
