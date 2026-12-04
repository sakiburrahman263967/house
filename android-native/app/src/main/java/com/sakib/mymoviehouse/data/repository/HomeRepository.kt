package com.sakib.mymoviehouse.data.repository

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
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
import com.sakib.mymoviehouse.data.remote.IptvClient
import com.sakib.mymoviehouse.data.remote.LoadedCs3PluginInfo
import com.sakib.mymoviehouse.data.remote.MovieBoxDramachiClient
import com.sakib.mymoviehouse.data.remote.ResolvedTrailer
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.remote.StremioAddonManager
import com.sakib.mymoviehouse.data.remote.TmdbClient
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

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
            PersistentApiCache.invalidateNamespace("tmdb_catalog")
            PersistentApiCache.invalidateNamespace("tmdb_platform")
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

    data class CachedStreamScanResult(
        val streams: List<Stream> = emptyList(),
        val addonStatuses: List<AddonScanStatus> = emptyList(),
    )

    fun getCachedHomeSnapshot(allowStale: Boolean = true): PersistentApiCache.CacheResult<HomeSnapshotCache>? {
        val sig = LocalSourcesStore.computeSourcesSignature()
        return PersistentApiCache.get(
            namespace = NS_HOME_SNAPSHOT,
            key = sig,
            clazz = HomeSnapshotCache::class.java,
            allowStale = allowStale,
        )?.takeIf { it.value.homeRows.isNotEmpty() || it.value.catalogDefs.isNotEmpty() }
    }

    fun saveHomeSnapshot(homeRows: List<Catalog>, catalogDefs: List<Catalog>, iptvCount: Int) {
        if (homeRows.isEmpty() && catalogDefs.isEmpty()) return
        val sig = LocalSourcesStore.computeSourcesSignature()
        PersistentApiCache.put(
            namespace = NS_HOME_SNAPSHOT,
            key = sig,
            value = HomeSnapshotCache(homeRows = homeRows, catalogDefs = catalogDefs, iptvCount = iptvCount),
            ttlMs = TTL_HOME_6H,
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
        (stremioJob.await() + customCsJob.await()).distinctBy { it.catalogKey }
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
        if (addonId == "tmdb-native" || catalogId.startsWith("tmdb_")) {
            return if (PrefsStore.getTmdbApiKey().isNotBlank()) {
                tmdbClient.fetchCatalogById(catalogId, page = page)
            } else emptyList()
        }
        if (addonId.startsWith("cloudstream-", ignoreCase = true) || catalogId.startsWith("cs_")) {
            val extraKey = extra.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
            val csCacheKey = "$addonId|$type|$catalogId|$extraKey"
            if (!forceRefresh) {
                PersistentApiCache.getTyped<List<Meta>>(NS_CS_CATALOG, csCacheKey)?.let { cached ->
                    if (cached.value.isNotEmpty()) return cached.value
                }
            }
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
            if (scraped.isNotEmpty()) {
                PersistentApiCache.put(NS_CS_CATALOG, csCacheKey, scraped, TTL_HOME_6H)
            }
            return scraped
        }
        return StremioAddonManager.fetchCatalog(addonId, type, catalogId, extra, forceRefresh = forceRefresh)
    }

    suspend fun fetchPlatformContent(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
    ): List<Meta> {
        if (PrefsStore.getTmdbApiKey().isBlank()) return emptyList()
        return tmdbClient.fetchPlatformContent(
            platformName = platformName,
            category = category,
            platformId = platformId,
        )
    }

    // ─── Search, Meta, Episodes, Credits, Similar ───
    suspend fun search(query: String): List<Meta> = coroutineScope {
        val q = query.trim()
        if (q.isBlank()) return@coroutineScope emptyList()
        val searchKey = "${q.lowercase()}|${LocalSourcesStore.computeSourcesSignature()}"
        PersistentApiCache.getTyped<List<Meta>>(NS_SEARCH, searchKey)?.let { cached ->
            if (cached.value.isNotEmpty()) return@coroutineScope cached.value
        }
        val addonSearchDef = async { runCatching { StremioAddonManager.searchEnabledAddons(q) }.getOrDefault(emptyList()) }
        val tmdbDef = async {
            if (PrefsStore.getTmdbApiKey().isNotBlank()) {
                runCatching { tmdbClient.search(q) }.getOrDefault(emptyList())
            } else emptyList()
        }
        val mbDef = async {
            if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX)) {
                runCatching { MovieBoxDramachiClient.searchMovieBox(q) }.getOrDefault(emptyList())
            } else emptyList()
        }
        val drDef = async {
            if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_DRAMACHI)) {
                runCatching { MovieBoxDramachiClient.searchDramachi(q) }.getOrDefault(emptyList())
            } else emptyList()
        }
        val combined = (addonSearchDef.await() + tmdbDef.await() + mbDef.await() + drDef.await())
            .distinctBy { it.imdbId ?: it.id.ifBlank { "${it.type}:${it.displayTitle}" } }
        if (combined.isNotEmpty()) {
            PersistentApiCache.put(NS_SEARCH, searchKey, combined, TTL_SEARCH_1H)
        }
        combined
    }

    open suspend fun fetchMeta(type: String, id: String): Meta {
        val metaCacheKey = "$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
        PersistentApiCache.get(NS_META, metaCacheKey, Meta::class.java)?.let { cached ->
            return cached.value
        }
        if (DirectSiteScrapers.isCustomScrapedId(id)) {
            DirectSiteScrapers.getCustomMeta(id)?.let {
                PersistentApiCache.put(NS_META, metaCacheKey, it, TTL_META_24H)
                return it
            }
        }
        if (id.startsWith("mb:")) {
            MovieBoxDramachiClient.getMovieBoxMeta(id)?.let {
                val norm = normalizeMetaSeasons(it)
                PersistentApiCache.put(NS_META, metaCacheKey, norm, TTL_META_24H)
                return norm
            }
        }
        if (id.startsWith("dr:")) {
            MovieBoxDramachiClient.getDramachiMeta(id)?.let {
                val norm = normalizeMetaSeasons(it)
                PersistentApiCache.put(NS_META, metaCacheKey, norm, TTL_META_24H)
                return norm
            }
        }
        var merged = coroutineScope {
            val addonMetaDef = async {
                runCatching { StremioAddonManager.fetchMetaFromAddons(type, id) }.getOrNull()
            }
            val tmdbDef = async {
                if (PrefsStore.getTmdbApiKey().isNotBlank()) {
                    runCatching { tmdbClient.fetchMeta(type, id) }.getOrNull()
                } else null
            }
            val adMeta = addonMetaDef.await()
            val tmdbMeta = tmdbDef.await()
            when {
                adMeta != null && tmdbMeta != null -> {
                    val primaryVideos = if (adMeta.safeVideos.size >= tmdbMeta.safeVideos.size) adMeta.safeVideos else tmdbMeta.safeVideos
                    val secondaryVideos = if (adMeta.safeVideos.size >= tmdbMeta.safeVideos.size) tmdbMeta.safeVideos else adMeta.safeVideos
                    adMeta.copy(
                        tmdbId = adMeta.tmdbId ?: tmdbMeta.tmdbId,
                        imdbId = adMeta.imdbId ?: tmdbMeta.imdbId,
                        poster = adMeta.poster ?: tmdbMeta.poster,
                        background = adMeta.background ?: tmdbMeta.background,
                        description = adMeta.description?.takeIf { it.isNotBlank() } ?: tmdbMeta.description,
                        cast = adMeta.safeCast.ifEmpty { tmdbMeta.safeCast },
                        genres = adMeta.safeGenres.ifEmpty { tmdbMeta.safeGenres },
                        director = adMeta.safeDirector.ifEmpty { tmdbMeta.safeDirector },
                        seasons = (adMeta.safeSeasons + tmdbMeta.safeSeasons)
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
                        trailers = (adMeta.safeTrailers + tmdbMeta.safeTrailers)
                            .distinctBy { it.source?.trim().orEmpty() }
                            .filter { !it.source.isNullOrBlank() },
                    )
                }
                adMeta != null -> adMeta
                else -> tmdbMeta
            }
        }

        val currentMerged = merged
        if (currentMerged != null) {
            val isSeries = currentMerged.type.equals("series", ignoreCase = true) || currentMerged.type.equals("tv", ignoreCase = true)
            val distinctSeasonsCount = currentMerged.safeVideos.mapNotNull { it.season }.filter { it > 0 }.distinct().size
            val imdbCandidate = currentMerged.imdbId?.takeIf { it.startsWith("tt", ignoreCase = true) }
            if (isSeries && distinctSeasonsCount <= 1 && imdbCandidate != null && !imdbCandidate.equals(id.substringBefore(":"), ignoreCase = true)) {
                val imdbAddonMeta = runCatching { StremioAddonManager.fetchMetaFromAddons("series", imdbCandidate) }.getOrNull()
                if (imdbAddonMeta != null) {
                    merged = currentMerged.copy(
                        poster = currentMerged.poster?.takeIf { it.isNotBlank() } ?: imdbAddonMeta.poster,
                        background = currentMerged.background?.takeIf { it.isNotBlank() } ?: imdbAddonMeta.background,
                        description = currentMerged.description?.takeIf { it.isNotBlank() } ?: imdbAddonMeta.description,
                        genres = currentMerged.safeGenres.ifEmpty { imdbAddonMeta.safeGenres },
                        cast = currentMerged.safeCast.ifEmpty { imdbAddonMeta.safeCast },
                        director = currentMerged.safeDirector.ifEmpty { imdbAddonMeta.safeDirector },
                        seasons = (imdbAddonMeta.safeSeasons + currentMerged.safeSeasons)
                            .sortedByDescending { it.episodeCount }
                            .distinctBy { it.seasonNumber }
                            .sortedWith(compareBy<Season> { if (it.seasonNumber > 0) 0 else 1 }.thenBy { it.seasonNumber }),
                        videos = (imdbAddonMeta.safeVideos + currentMerged.safeVideos)
                            .distinctBy { "${it.season ?: 1}:${it.episode ?: it.number ?: 0}" }
                            .sortedWith(compareBy<com.sakib.mymoviehouse.data.model.Video> { it.season ?: 1 }.thenBy { it.episode ?: it.number ?: 0 }),
                        trailers = (currentMerged.safeTrailers + imdbAddonMeta.safeTrailers)
                            .distinctBy { it.source?.trim().orEmpty() }
                            .filter { !it.source.isNullOrBlank() },
                    )
                }
            }
        }

        val metaCacheKey = "$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
        val resolved = merged?.let { normalizeMetaSeasons(it) }
            ?: throw IllegalStateException("Metadata not found for \"$id\".")
        PersistentApiCache.put(NS_META, metaCacheKey, resolved, TTL_META_24H)
        return resolved
    }

    private fun normalizeMetaSeasons(meta: Meta): Meta = normalizeMetaSeasonsModel(meta)

    open suspend fun fetchSimilar(type: String, id: String): List<Meta> {
        if (DirectSiteScrapers.isCustomScrapedId(id) || id.startsWith("mb:") || id.startsWith("dr:") || PrefsStore.getTmdbApiKey().isBlank()) {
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
        if (DirectSiteScrapers.isCustomScrapedId(id) || PrefsStore.getTmdbApiKey().isBlank()) {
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
        val epCacheKey = "$id|$seasonNumber|${imdbId.orEmpty()}|${LocalSourcesStore.computeSourcesSignature()}"
        PersistentApiCache.getTyped<List<Episode>>(NS_EPISODES, epCacheKey)?.let { cached ->
            if (cached.value.isNotEmpty()) return cached.value
        }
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
                if (mbEps.isNotEmpty()) {
                    PersistentApiCache.put(NS_EPISODES, epCacheKey, mbEps, TTL_EPISODES_12H)
                }
                return mbEps
            }
        }

        val candidateIds = buildList {
            add(baseId)
            val cleanImdb = imdbId?.substringBefore(":")?.trim()
            if (!cleanImdb.isNullOrBlank() && !cleanImdb.equals(baseId, ignoreCase = true)) {
                add(cleanImdb)
            }
        }

        for (candidate in candidateIds) {
            val addonMeta = runCatching { StremioAddonManager.fetchMetaFromAddons("series", candidate) }.getOrNull()
                ?: runCatching { StremioAddonManager.fetchMetaFromAddons("tv", candidate) }.getOrNull()
            if (addonMeta != null && addonMeta.safeVideos.isNotEmpty()) {
                val validIds = (candidateIds + listOfNotNull(addonMeta.id.substringBefore(":"), addonMeta.imdbId))
                    .filter { it.isNotBlank() }
                val seasonEps = addonMeta.safeVideos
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
                if (seasonEps.isNotEmpty()) {
                    PersistentApiCache.put(NS_EPISODES, epCacheKey, seasonEps, TTL_EPISODES_12H)
                    return seasonEps
                }
            }
        }

        for (candidate in candidateIds.filter { it.startsWith("tt", ignoreCase = true) }) {
            val cinemetaMeta = runCatching { StremioAddonManager.fetchCinemetaMeta("series", candidate) }.getOrNull()
            if (cinemetaMeta != null && cinemetaMeta.safeVideos.isNotEmpty()) {
                val seasonEps = cinemetaMeta.safeVideos
                    .filter { (it.season ?: 1) == seasonNumber }
                    .mapIndexed { idx, v ->
                        val epNum = v.episode ?: v.number ?: (idx + 1)
                        Episode(
                            id = v.id ?: "$candidate:$seasonNumber:$epNum",
                            episodeNumber = epNum,
                            seasonNumber = v.season ?: seasonNumber,
                            name = v.title ?: v.name ?: "Episode $epNum",
                            overview = v.overview ?: "",
                            stillPath = v.thumbnail ?: cinemetaMeta.poster,
                            airDate = v.released?.take(10) ?: "",
                        )
                    }
                    .distinctBy { it.episodeNumber }
                    .sortedBy { it.episodeNumber }
                if (seasonEps.isNotEmpty()) {
                    PersistentApiCache.put(NS_EPISODES, epCacheKey, seasonEps, TTL_EPISODES_12H)
                    return seasonEps
                }
            }
        }

        if (PrefsStore.getTmdbApiKey().isNotBlank()) {
            for (candidate in candidateIds) {
                val eps = runCatching { tmdbClient.fetchSeasonEpisodes("series", candidate, seasonNumber) }.getOrDefault(emptyList())
                if (eps.isNotEmpty()) {
                    PersistentApiCache.put(NS_EPISODES, epCacheKey, eps, TTL_EPISODES_12H)
                    return eps
                }
            }
        }
        return emptyList()
    }

    open suspend fun fetchSubtitles(
        type: String,
        id: String,
        meta: Meta? = null,
    ): List<SubtitleTrack> {
        if (!LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX) && !id.startsWith("mb:")) {
            return emptyList()
        }
        val subCacheKey = "$type|$id"
        PersistentApiCache.getTyped<List<SubtitleTrack>>(NS_SUBTITLES, subCacheKey)?.let { cached ->
            if (cached.value.isNotEmpty()) return cached.value
        }
        val isSeries = type.equals("series", true) || type.equals("tv", true)
        val (_, season, episode) = extractSeriesTarget(id, isSeries)
        val title = meta?.displayTitle?.takeIf { it != "Untitled" } ?: return emptyList()
        val year = meta.displayYear.takeIf { it.length >= 4 }
        val subs = runCatching {
            MovieBoxDramachiClient.getMovieBoxSubtitles(
                title = title,
                year = year,
                type = if (isSeries) "series" else "movie",
                season = season,
                episode = episode,
                explicitId = id.takeIf { it.startsWith("mb:") },
            )
        }.getOrDefault(emptyList())
        if (subs.isNotEmpty()) {
            PersistentApiCache.put(NS_SUBTITLES, subCacheKey, subs, TTL_HOME_6H)
        }
        return subs
    }

    open suspend fun fetchStreams(type: String, id: String, meta: Meta? = null): List<Stream> =
        fetchStreamsStreaming(type, id, meta, onStreamsBatch = null, onAddonStatus = {})

    /**
     * Fetches and merges streams directly on-device with live per-addon status updates.
     * Reuses PersistentApiCache results across navigation/restarts when active sources are unchanged.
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
        onStreamsBatch = onStreamsBatch,
        onAddonStatus = onAddonStatus,
    )

    private suspend fun fetchStreamsStreamingInternal(
        type: String,
        id: String,
        meta: Meta? = null,
        forceRefresh: Boolean = false,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
        onAddonStatus: suspend (AddonScanStatus) -> Unit,
    ): List<Stream> = coroutineScope {
        val streamsCacheKey = "$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
        if (!forceRefresh) {
            PersistentApiCache.get(
                namespace = NS_STREAMS,
                key = streamsCacheKey,
                clazz = CachedStreamScanResult::class.java,
            )?.let { cached ->
                if (cached.value.streams.isNotEmpty()) {
                    cached.value.addonStatuses.forEach { st -> onAddonStatus(st) }
                    onStreamsBatch?.invoke(cached.value.streams)
                    AppLogger.streams("fetchStreamsStreaming CACHE HIT id=$id streams=${cached.value.streams.size} statuses=${cached.value.addonStatuses.size}")
                    return@coroutineScope cached.value.streams
                }
            }
        }

        val recordedStatuses = ConcurrentHashMap<String, AddonScanStatus>()
        val trackingStatusCallback: suspend (AddonScanStatus) -> Unit = { st ->
            recordedStatuses[st.id] = st
            onAddonStatus(st)
        }
        if (DirectSiteScrapers.isCustomScrapedId(id)) {
            val t0 = System.currentTimeMillis()
            val providerTitle = if (id.startsWith("cs:film1k:", ignoreCase = true)) "Film1K" else "Direct Site Extractor"
            trackingStatusCallback(AddonScanStatus(id = "cs-direct", name = providerTitle, status = "loading"))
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
            AppLogger.streams("source=$providerTitle count=${inspectable.size} error='${outcome.errorReason.orEmpty()}' (${System.currentTimeMillis() - t0}ms)")
            trackingStatusCallback(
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
                PersistentApiCache.put(
                    namespace = NS_STREAMS,
                    key = streamsCacheKey,
                    value = CachedStreamScanResult(inspectable, recordedStatuses.values.toList()),
                    ttlMs = TTL_STREAMS_2H,
                )
            }
            return@coroutineScope inspectable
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
                StremioAddonManager.fetchRawStreamsWithStatus(type, stremioTargetId, trackingStatusCallback, onStreamsBatch)
            }.getOrDefault(emptyList())
        }

        val movieBoxDeferred = async {
            if (!useMovieBox || title.isNullOrBlank()) emptyList()
            else fetchWithTimeoutStatus(
                id = "moviebox-tui",
                name = "MovieBox Sources",
                timeoutMs = 15_000L,
                onAddonStatus = trackingStatusCallback,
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
            else fetchWithTimeoutStatus(
                id = "dramachi",
                name = "Dramachi",
                onAddonStatus = trackingStatusCallback,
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
                onAddonStatus = trackingStatusCallback,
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
            else fetchWithTimeoutStatus(
                id = "bdix-emby",
                name = "Emby & BDIX FTP",
                onAddonStatus = trackingStatusCallback,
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
            } else fetchWithTimeoutStatus(
                id = "cs3-dex",
                name = "CloudStream (.cs3)",
                timeoutMs = 15_000L,
                onAddonStatus = trackingStatusCallback,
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

        val merged = (ftpDeferred.await() +
            embyBdixDeferred.await() +
            movieBoxDeferred.await() +
            dramachiDeferred.await() +
            cs3Deferred.await() +
            stremioDeferred.await())
            .filter { StreamUrlResolver.isInspectableStream(it) }
            .distinctBy {
                "${it.addonId.orEmpty()}|${it.url.orEmpty()}|${it.rawUrl.orEmpty()}|${it.externalUrl.orEmpty()}|${it.infoHash.orEmpty()}|${it.ytId.orEmpty()}|${it.name.orEmpty()}|${it.title.orEmpty()}"
            }
        AppLogger.streams("fetchStreamsStreaming merged=${merged.size} for id=$id")
        if (merged.isNotEmpty()) {
            PersistentApiCache.put(
                namespace = NS_STREAMS,
                key = streamsCacheKey,
                value = CachedStreamScanResult(merged, recordedStatuses.values.toList()),
                ttlMs = TTL_STREAMS_2H,
            )
        }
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

        val retriedStreams = when (sourceId) {
            "moviebox-tui" -> if (title.isBlank()) emptyList() else fetchWithTimeoutStatus(
                id = "moviebox-tui",
                name = "MovieBox Sources",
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
            "dramachi" -> if (title.isBlank()) emptyList() else fetchWithTimeoutStatus(
                id = "dramachi",
                name = "Dramachi",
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
            "cs3-dex" -> if (title.isBlank()) emptyList() else fetchWithTimeoutStatus(
                id = "cs3-dex",
                name = "CloudStream (.cs3)",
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
        if (retriedStreams.isNotEmpty()) {
            val streamsCacheKey = "$type|$id|${LocalSourcesStore.computeSourcesSignature()}"
            PersistentApiCache.invalidate(NS_STREAMS, streamsCacheKey)
        }
        retriedStreams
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
        val updated = LocalSourcesStore.getIptvPlaylists().filterNot { it.id == id }
        LocalSourcesStore.saveIptvPlaylists(updated)
        iptvClient.refreshAllChannels()
        return updated
    }

    suspend fun toggleIptvPlaylist(id: String): List<IptvPlaylist> {
        val updated = LocalSourcesStore.getIptvPlaylists().map { pl ->
            if (pl.id == id) pl.copy(enabled = !pl.enabled) else pl
        }
        LocalSourcesStore.saveIptvPlaylists(updated)
        iptvClient.refreshAllChannels()
        return updated
    }

    suspend fun refreshIptvChannels(): IptvRefreshResponse {
        val channels = iptvClient.refreshAllChannels()
        return IptvRefreshResponse(
            success = true,
            count = channels.size,
            playlists = LocalSourcesStore.getIptvPlaylists(),
        )
    }

    suspend fun fetchIptvChannels(
        category: String = "",
        search: String = "",
    ): IptvChannelsResponse {
        var channels = LocalSourcesStore.getCachedIptvChannels()
        val playlists = LocalSourcesStore.getIptvPlaylists()
        if (channels.isEmpty() && playlists.any { it.enabled }) {
            channels = iptvClient.refreshAllChannels()
        }
        val filtered = channels.filter { ch ->
            val catOk = category.isBlank() || category.equals("All", true) ||
                ch.category.equals(category, true) || ch.group.equals(category, true)
            val qOk = search.isBlank() || ch.name.contains(search, true)
            catOk && qOk
        }
        val cats = channels.mapNotNull { it.category ?: it.group }.distinct()
        return IptvChannelsResponse(total = filtered.size, channels = filtered, categories = cats)
    }

    suspend fun fetchIptvCategories(): List<String> =
        fetchIptvChannels().categories

    companion object {
        private const val NS_HOME_SNAPSHOT = "home_snapshot"
        private const val NS_CS_CATALOG = "cs_catalog"
        private const val NS_SEARCH = "search_results"
        private const val NS_META = "merged_meta"
        private const val NS_EPISODES = "season_episodes"
        private const val NS_SUBTITLES = "subtitles"
        private const val NS_STREAMS = "stream_resources"
        private const val TTL_SEARCH_1H = 60L * 60L * 1000L
        private const val TTL_STREAMS_2H = 2L * 60L * 60L * 1000L
        private const val TTL_HOME_6H = 6L * 60L * 60L * 1000L
        private const val TTL_EPISODES_12H = 12L * 60L * 60L * 1000L
        private const val TTL_META_24H = 24L * 60L * 60L * 1000L
    }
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
