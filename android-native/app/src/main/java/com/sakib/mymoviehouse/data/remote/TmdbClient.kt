package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.CacheKind
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PersonCreditsResponse
import com.sakib.mymoviehouse.data.model.PersonInfo
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct on-device TMDB v3 client using OkHttp + Gson + Room http_cache (zero external backend).
 * Cache keys omit the API key and are SHA-256 hashed before DB persistence.
 */
class TmdbClient {

    private data class TmdbCatalogDef(
        val id: String,
        val type: String,
        val name: String,
        val path: String,
    )

    private data class PlatformDiscoverConfig(
        val providerId: String? = null,
        val region: String? = null,
        val companies: String? = null,
        val networks: String? = null,
        val keywords: String? = null,
        val query: String? = null,
        val originalLanguage: String? = null,
        val includeAdult: Boolean = false,
    )

    data class PlatformCategoryDef(
        val id: String,
        val title: String,
        val type: String,
        val endpoint: String,
        val queryParams: String,
    )

    private val metaCache = ConcurrentHashMap<String, Meta>()
    private val similarCache = ConcurrentHashMap<String, List<Meta>>()
    private val platformCache = ConcurrentHashMap<String, List<Meta>>()
    private val platformCategoryCache = ConcurrentHashMap<String, Catalog>()
    private val personCache = ConcurrentHashMap<String, PersonCreditsResponse>()

    private val apiKey: String
        get() = PrefsStore.getTmdbApiKey().trim()

    private val catalogDefs = listOf(
        TmdbCatalogDef("tmdb_trending_movies", "movie", "TMDB Trending Movies", "/trending/movie/week"),
        TmdbCatalogDef("tmdb_popular_movies", "movie", "TMDB Popular Movies", "/movie/popular"),
        TmdbCatalogDef("tmdb_toprated_movies", "movie", "TMDB Top Rated Movies", "/movie/top_rated"),
        TmdbCatalogDef("tmdb_upcoming_movies", "movie", "TMDB Upcoming Movies", "/movie/upcoming"),
        TmdbCatalogDef("tmdb_trending_series", "series", "TMDB Trending Series", "/trending/tv/week"),
        TmdbCatalogDef("tmdb_popular_series", "series", "TMDB Popular Series", "/tv/popular"),
        TmdbCatalogDef("tmdb_toprated_series", "series", "TMDB Top Rated Series", "/tv/top_rated"),
        TmdbCatalogDef("tmdb_action_movies", "movie", "Action & Adventure", "/discover/movie?with_genres=28,12&sort_by=popularity.desc"),
        TmdbCatalogDef("tmdb_scifi_movies", "movie", "Sci-Fi & Fantasy", "/discover/movie?with_genres=878,14&sort_by=popularity.desc"),
        TmdbCatalogDef("tmdb_animation", "movie", "Animation & Family", "/discover/movie?with_genres=16,10751&sort_by=popularity.desc"),
        TmdbCatalogDef("tmdb_hindi_cinema", "movie", "Bollywood & Hindi Cinema", "/discover/movie?with_original_language=hi&sort_by=popularity.desc"),
        TmdbCatalogDef("tmdb_kdrama_series", "series", "K-Drama & Korean Series", "/discover/tv?with_original_language=ko&sort_by=popularity.desc"),
        TmdbCatalogDef("tmdb_anime_series", "series", "Anime Series", "/discover/tv?with_genres=16&with_original_language=ja&sort_by=popularity.desc"),
    )

    private val platformConfigs: Map<String, PlatformDiscoverConfig> = mapOf(
        // Global (9)
        "netflix" to PlatformDiscoverConfig(providerId = "8", region = "US"),
        "amazon prime video" to PlatformDiscoverConfig(providerId = "9", region = "US"),
        "prime" to PlatformDiscoverConfig(providerId = "9", region = "US"),
        "hbo max" to PlatformDiscoverConfig(providerId = "384", region = "US"),
        "hbo" to PlatformDiscoverConfig(providerId = "384", region = "US"),
        "disney+" to PlatformDiscoverConfig(providerId = "337", region = "US"),
        "disney" to PlatformDiscoverConfig(providerId = "337", region = "US"),
        "apple tv+" to PlatformDiscoverConfig(providerId = "350", region = "US"),
        "apple" to PlatformDiscoverConfig(providerId = "350", region = "US"),
        "paramount+" to PlatformDiscoverConfig(providerId = "531", region = "US"),
        "paramount" to PlatformDiscoverConfig(providerId = "531", region = "US"),
        "hulu" to PlatformDiscoverConfig(providerId = "15", region = "US"),
        "peacock" to PlatformDiscoverConfig(providerId = "386", region = "US"),
        "youtube premium" to PlatformDiscoverConfig(providerId = "188", region = "US"),
        "ytpremium" to PlatformDiscoverConfig(providerId = "188", region = "US"),
        // India (10)
        "jiohotstar" to PlatformDiscoverConfig(providerId = "122|220", region = "IN"),
        "sonyliv" to PlatformDiscoverConfig(providerId = "237", region = "IN"),
        "zee5" to PlatformDiscoverConfig(providerId = "232", region = "IN"),
        "hoichoi (bengali)" to PlatformDiscoverConfig(providerId = "315", region = "IN", query = "Hoichoi"),
        "hoichoi-in" to PlatformDiscoverConfig(providerId = "315", region = "IN", query = "Hoichoi"),
        "aha" to PlatformDiscoverConfig(providerId = "532", region = "IN"),
        "aha (telugu/south)" to PlatformDiscoverConfig(providerId = "532", region = "IN"),
        "sunnxt" to PlatformDiscoverConfig(providerId = "309", region = "IN"),
        "sun nxt" to PlatformDiscoverConfig(providerId = "309", region = "IN"),
        "mx player" to PlatformDiscoverConfig(providerId = "175", region = "IN"),
        "mxplayer" to PlatformDiscoverConfig(providerId = "175", region = "IN"),
        "lionsgate play" to PlatformDiscoverConfig(providerId = "480", region = "IN"),
        "lionsgate" to PlatformDiscoverConfig(providerId = "480", region = "IN"),
        "manoramamax" to PlatformDiscoverConfig(query = "Malayalam"),
        "manorama" to PlatformDiscoverConfig(query = "Malayalam"),
        "eros now" to PlatformDiscoverConfig(providerId = "218", region = "IN"),
        "erosnow" to PlatformDiscoverConfig(providerId = "218", region = "IN"),
        // Bangladesh (9)
        "hoichoi bd" to PlatformDiscoverConfig(query = "Hoichoi", originalLanguage = "bn"),
        "hoichoi-bd" to PlatformDiscoverConfig(query = "Hoichoi", originalLanguage = "bn"),
        "chorki" to PlatformDiscoverConfig(query = "Chorki", originalLanguage = "bn"),
        "bongo bd" to PlatformDiscoverConfig(query = "Bongo", originalLanguage = "bn"),
        "bongobd" to PlatformDiscoverConfig(query = "Bongo", originalLanguage = "bn"),
        "bioscope" to PlatformDiscoverConfig(query = "Bengali", originalLanguage = "bn"),
        "toffee" to PlatformDiscoverConfig(query = "Bangladeshi", originalLanguage = "bn"),
        "binge" to PlatformDiscoverConfig(query = "Binge", originalLanguage = "bn"),
        "iscreen" to PlatformDiscoverConfig(originalLanguage = "bn"),
        "deeptoplay" to PlatformDiscoverConfig(query = "Deepto", originalLanguage = "bn"),
        "cinematic" to PlatformDiscoverConfig(originalLanguage = "bn"),
        // Pakistan (10)
        "netflix pakistan" to PlatformDiscoverConfig(providerId = "8", region = "PK"),
        "netflix-pk" to PlatformDiscoverConfig(providerId = "8", region = "PK"),
        "tamasha" to PlatformDiscoverConfig(query = "Pakistani", originalLanguage = "ur"),
        "tapmad" to PlatformDiscoverConfig(query = "Urdu", originalLanguage = "ur"),
        "urduflix" to PlatformDiscoverConfig(query = "Urdu", originalLanguage = "ur"),
        "mjunoon" to PlatformDiscoverConfig(query = "Pakistani", originalLanguage = "ur"),
        "mjunoon.tv" to PlatformDiscoverConfig(query = "Pakistani", originalLanguage = "ur"),
        "shoq" to PlatformDiscoverConfig(query = "Pakistani", originalLanguage = "ur"),
        "vidly" to PlatformDiscoverConfig(query = "Lollywood", originalLanguage = "ur"),
        "vidly.tv" to PlatformDiscoverConfig(query = "Lollywood", originalLanguage = "ur"),
        "ary zap" to PlatformDiscoverConfig(query = "ARY Digital", originalLanguage = "ur"),
        "aryzap" to PlatformDiscoverConfig(query = "ARY Digital", originalLanguage = "ur"),
        "harpal geo" to PlatformDiscoverConfig(query = "Geo TV", originalLanguage = "ur"),
        "harpalgeo" to PlatformDiscoverConfig(query = "Geo TV", originalLanguage = "ur"),
        "iflix" to PlatformDiscoverConfig(providerId = "21"),
        // Adult 18+ (15)
        "ullu" to PlatformDiscoverConfig(networks = "2902", companies = "134066", includeAdult = true),
        "altt" to PlatformDiscoverConfig(networks = "2112", companies = "109229", includeAdult = true),
        "altt (altbalaji)" to PlatformDiscoverConfig(networks = "2112", companies = "109229", includeAdult = true),
        "vivamax" to PlatformDiscoverConfig(companies = "149142", includeAdult = true),
        "kooku" to PlatformDiscoverConfig(companies = "148435", includeAdult = true),
        "desiflix" to PlatformDiscoverConfig(companies = "134066|148435|157152", includeAdult = true),
        "neonx vip" to PlatformDiscoverConfig(companies = "134066|148435", keywords = "256466|155477", includeAdult = true),
        "neonxvip" to PlatformDiscoverConfig(companies = "134066|148435", keywords = "256466|155477", includeAdult = true),
        "moodx" to PlatformDiscoverConfig(keywords = "256466|155477", includeAdult = true),
        "hotx vip" to PlatformDiscoverConfig(keywords = "256466|155477|362757", includeAdult = true),
        "hotxvip" to PlatformDiscoverConfig(keywords = "256466|155477|362757", includeAdult = true),
        "hulchul" to PlatformDiscoverConfig(query = "Hulchul", keywords = "256466|155477", includeAdult = true),
        "prime flix" to PlatformDiscoverConfig(companies = "160230|157152", includeAdult = true),
        "primeflix" to PlatformDiscoverConfig(companies = "160230|157152", includeAdult = true),
        "nueflicks" to PlatformDiscoverConfig(companies = "149989", includeAdult = true),
        "boomex" to PlatformDiscoverConfig(companies = "157152|134066", keywords = "256466", includeAdult = true),
        "showx" to PlatformDiscoverConfig(keywords = "256466|155477", includeAdult = true),
        "faphouse" to PlatformDiscoverConfig(keywords = "256466|155477", companies = "114045", includeAdult = true),
        "adult time" to PlatformDiscoverConfig(companies = "114045", keywords = "256466", includeAdult = true),
        "adulttime" to PlatformDiscoverConfig(companies = "114045", keywords = "256466", includeAdult = true),
    )

    suspend fun validateKey(candidateKey: String): Boolean {
        val clean = candidateKey.trim()
        if (clean.isBlank()) return false
        return try {
            val url = "$TMDB_BASE/configuration?api_key=${enc(clean)}"
            val res = HttpClients.getJson<JsonObject>(url)
            res?.has("images") == true
        } catch (_: Exception) {
            false
        }
    }

    fun getCatalogDefinitions(): List<Catalog> = catalogDefs.map { def ->
        Catalog(
            addonId = "tmdb-native",
            addonName = "TMDB",
            id = def.id,
            type = def.type,
            name = def.name,
        )
    }

    suspend fun fetchCatalogById(catalogId: String, page: Int = 1, forceRefresh: Boolean = false): List<Meta> {
        val def = catalogDefs.firstOrNull { it.id == catalogId } ?: return emptyList()
        return fetchCatalogDef(def, page, forceRefresh)?.items.orEmpty()
    }

    suspend fun fetchHomeCatalogs(forceRefresh: Boolean = false): List<Catalog> = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope emptyList()
        catalogDefs.map { def ->
            async { fetchCatalogDef(def, 1, forceRefresh) }
        }.awaitAll().filterNotNull()
    }

    suspend fun discoverForCloudStream(isTv: Boolean, queryParams: String, forceRefresh: Boolean = false): List<Meta> {
        if (apiKey.isBlank()) return emptyList()
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val res = HttpCacheRepository.cachedFetchTyped<List<Meta>>(
            key = "tmdb|discover_cs|$isTv|$queryParams",
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "tmdb-native",
            forceRefresh = forceRefresh,
            fetcher = { _ ->
                val media = if (isTv) "tv" else "movie"
                val url = "$TMDB_BASE/discover/$media?$queryParams&api_key=$apiKey"
                val json = HttpClients.getJson<JsonObject>(url) ?: return@cachedFetchTyped null
                val results = json.getAsJsonArray("results") ?: JsonArray()
                val parsed = parseTmdbList(results, defaultType = if (isTv) "series" else "movie")
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(parsed),
                    isEmptyPayload = parsed.isEmpty(),
                )
            },
        )
        return res?.value.orEmpty()
    }

    private suspend fun fetchCatalogDef(
        def: TmdbCatalogDef,
        page: Int,
        forceRefresh: Boolean = false,
    ): Catalog? {
        if (apiKey.isBlank()) return null
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val res = HttpCacheRepository.cachedFetchTyped<Catalog>(
            key = "tmdb|catalog|${def.id}|${page.coerceAtLeast(1)}",
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "tmdb-native",
            forceRefresh = forceRefresh,
            fetcher = { existingEtag ->
                val sep = if (def.path.contains("?")) "&" else "?"
                val url = "$TMDB_BASE${def.path}${sep}api_key=$apiKey&page=${page.coerceAtLeast(1)}"
                val http = HttpClients.getStringWithMeta(url, ifNoneMatch = existingEtag)
                when {
                    http.notModified -> HttpCacheEngine.RawFetchPayload(body = "", notModified = true, etag = http.etag)
                    http.isSuccess && !http.body.isNullOrBlank() -> {
                        val json = runCatching { HttpClients.gson.fromJson(http.body, JsonObject::class.java) }.getOrNull()
                            ?: return@cachedFetchTyped null
                        val results = json.getAsJsonArray("results") ?: JsonArray()
                        val defaultType = if (def.type == "series" || def.path.contains("/tv")) "series" else "movie"
                        val items = parseTmdbList(results, defaultType = defaultType)
                        if (items.isEmpty()) null
                        else {
                            val catalog = Catalog(
                                addonId = "tmdb-native",
                                addonName = "TMDB",
                                id = def.id,
                                type = def.type,
                                name = def.name,
                                items = items,
                            )
                            HttpCacheEngine.RawFetchPayload(
                                body = HttpClients.gson.toJson(catalog),
                                etag = http.etag,
                                isEmptyPayload = false,
                            )
                        }
                    }
                    else -> null
                }
            },
        )
        return res?.value?.takeIf { it.safeItems.isNotEmpty() }
    }

    suspend fun fetchPlatformContent(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
        forceRefresh: Boolean = false,
    ): List<Meta> = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope emptyList()
        val normKey = platformName.lowercase().trim()
        val optId = platformId.orEmpty().lowercase().trim()
        val cat = category.orEmpty().lowercase().trim()
        val cacheKey = "tmdb|platform|$normKey|$optId|$cat"
        if (!forceRefresh) {
            platformCache[cacheKey]?.let { return@coroutineScope it }
        }

        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<Meta>>(
            key = cacheKey,
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "tmdb-native",
            forceRefresh = forceRefresh,
            onRefreshed = { refreshed ->
                if (refreshed.isNotEmpty()) platformCache[cacheKey] = refreshed
            },
            fetcher = { _ ->
                val finalItems = fetchPlatformContentFromNetwork(normKey, optId, cat, platformName)
                    ?: return@cachedFetchTyped null
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(finalItems),
                    isEmptyPayload = finalItems.isEmpty(),
                )
            },
        )
        val items = cached?.value.orEmpty()
        if (items.isNotEmpty()) {
            platformCache[cacheKey] = items
        }
        items
    }

    fun getPlatformCategoryDefs(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
    ): List<PlatformCategoryDef> {
        val normKey = platformName.lowercase().trim()
        val optId = platformId.orEmpty().lowercase().trim()
        val cat = category.orEmpty().lowercase().trim()
        val config = platformConfigs[normKey] ?: platformConfigs[optId] ?: PlatformDiscoverConfig()
        val isAdult = config.includeAdult || cat == "adult" || normKey.contains("18+") || normKey.contains("adult")
        val adultParam = if (isAdult) "&include_adult=true" else ""
        val langParam = when {
            !config.originalLanguage.isNullOrBlank() -> "&with_original_language=${enc(config.originalLanguage)}"
            cat == "bd" -> "&with_original_language=bn"
            cat == "pk" -> "&with_original_language=ur"
            else -> ""
        }

        val commonFilter = when {
            !config.providerId.isNullOrBlank() -> {
                val regionParam = config.region?.let { "&watch_region=$it" }.orEmpty()
                "with_watch_providers=${enc(config.providerId)}$regionParam$adultParam$langParam"
            }
            !config.companies.isNullOrBlank() || !config.networks.isNullOrBlank() || !config.keywords.isNullOrBlank() -> {
                val compParam = config.companies?.let { "&with_companies=${enc(it)}" }.orEmpty()
                val kwParam = config.keywords?.let { "&with_keywords=${enc(it)}" }.orEmpty()
                "page=1$adultParam$compParam$kwParam$langParam"
            }
            else -> "page=1$adultParam$langParam"
        }

        val tvFilter = when {
            !config.providerId.isNullOrBlank() -> commonFilter
            !config.companies.isNullOrBlank() || !config.networks.isNullOrBlank() || !config.keywords.isNullOrBlank() -> {
                val compParam = config.companies?.let { "&with_companies=${enc(it)}" }.orEmpty()
                val netParam = config.networks?.let { "&with_networks=${enc(it)}" }.orEmpty()
                val kwParam = config.keywords?.let { "&with_keywords=${enc(it)}" }.orEmpty()
                "page=1$adultParam$compParam$netParam$kwParam$langParam"
            }
            else -> commonFilter
        }

        if (config.providerId.isNullOrBlank() && config.companies.isNullOrBlank() && config.networks.isNullOrBlank() && config.keywords.isNullOrBlank() && langParam.isBlank()) {
            val q = enc(config.query ?: platformName)
            return listOf(
                PlatformCategoryDef("featured", "Featured Titles", "movie", "/search/multi", "query=$q$adultParam&page=1"),
                PlatformCategoryDef("movies", "Movies", "movie", "/search/movie", "query=$q$adultParam&page=1"),
                PlatformCategoryDef("series", "Series", "series", "/search/tv", "query=$q$adultParam&page=1"),
                PlatformCategoryDef("top_movies", "Top Rated Movies", "movie", "/discover/movie", "$commonFilter&sort_by=vote_average.desc&vote_count.gte=120&page=1"),
                PlatformCategoryDef("top_series", "Top Rated Series", "series", "/discover/tv", "$tvFilter&sort_by=vote_average.desc&vote_count.gte=80&page=1"),
                PlatformCategoryDef("action_scifi", "Action & Sci-Fi", "movie", "/discover/movie", "$commonFilter&with_genres=28,12,878,14&sort_by=popularity.desc&page=1"),
                PlatformCategoryDef("drama_crime", "Drama & Crime", "series", "/discover/tv", "$tvFilter&with_genres=18,80,9648&sort_by=popularity.desc&page=1"),
                PlatformCategoryDef("comedy_family", "Comedy & Family", "movie", "/discover/movie", "$commonFilter&with_genres=35,10751,16&sort_by=popularity.desc&page=1"),
                PlatformCategoryDef("thriller_mystery", "Thriller & Mystery", "movie", "/discover/movie", "$commonFilter&with_genres=53,9648&sort_by=popularity.desc&page=1"),
                PlatformCategoryDef("horror_dark", "Horror & Supernatural", "movie", "/discover/movie", "$commonFilter&with_genres=27&sort_by=popularity.desc&page=1"),
                PlatformCategoryDef("animation_anime", "Animation & Anime", "series", "/discover/tv", "$tvFilter&with_genres=16&sort_by=popularity.desc&page=1"),
                PlatformCategoryDef("documentaries", "Documentaries & Specials", "movie", "/discover/movie", "$commonFilter&with_genres=99&sort_by=popularity.desc&page=1"),
            )
        }

        return listOf(
            PlatformCategoryDef("movies", "Movies", "movie", "/discover/movie", "$commonFilter&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("series", "Series", "series", "/discover/tv", "$tvFilter&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("top_movies", "Top Rated Movies", "movie", "/discover/movie", "$commonFilter&sort_by=vote_average.desc&vote_count.gte=150&page=1"),
            PlatformCategoryDef("top_series", "Top Rated Series", "series", "/discover/tv", "$tvFilter&sort_by=vote_average.desc&vote_count.gte=100&page=1"),
            PlatformCategoryDef("action_scifi", "Action & Sci-Fi", "movie", "/discover/movie", "$commonFilter&with_genres=28,12,878,14&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("drama_crime", "Drama & Crime", "series", "/discover/tv", "$tvFilter&with_genres=18,80,9648&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("comedy_family", "Comedy & Family", "movie", "/discover/movie", "$commonFilter&with_genres=35,10751,16&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("thriller_mystery", "Thriller & Mystery", "movie", "/discover/movie", "$commonFilter&with_genres=53,9648&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("horror_dark", "Horror & Supernatural", "movie", "/discover/movie", "$commonFilter&with_genres=27&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("animation_anime", "Animation & Anime", "series", "/discover/tv", "$tvFilter&with_genres=16&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("romance_indie", "Romance & Originals", "movie", "/discover/movie", "$commonFilter&with_genres=10749,18&sort_by=popularity.desc&page=1"),
            PlatformCategoryDef("documentaries", "Documentaries & Specials", "movie", "/discover/movie", "$commonFilter&with_genres=99&sort_by=popularity.desc&page=1"),
        )
    }

    suspend fun fetchPlatformCategoryRow(
        platformName: String,
        category: String?,
        platformId: String?,
        def: PlatformCategoryDef,
        forceRefresh: Boolean = false,
    ): Catalog {
        if (apiKey.isBlank()) {
            throw IllegalStateException("TMDB API key is missing")
        }
        val normKey = platformName.lowercase().trim()
        val optId = platformId.orEmpty().lowercase().trim()
        val cat = category.orEmpty().lowercase().trim()
        val cacheKey = "tmdb|plat_cat|$normKey|$optId|$cat|${def.id}"
        if (!forceRefresh) {
            platformCategoryCache[cacheKey]?.let { return it }
        }
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val res = HttpCacheRepository.cachedFetchTyped<Catalog>(
            key = cacheKey,
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "tmdb-native",
            forceRefresh = forceRefresh,
            onRefreshed = { refreshed ->
                platformCategoryCache[cacheKey] = refreshed
            },
            fetcher = { existingEtag ->
                val url = "$TMDB_BASE${def.endpoint}?api_key=$apiKey&${def.queryParams}"
                val http = HttpClients.getStringWithMeta(url, ifNoneMatch = existingEtag)
                when {
                    http.notModified -> HttpCacheEngine.RawFetchPayload(body = "", notModified = true, etag = http.etag)
                    http.isSuccess && !http.body.isNullOrBlank() -> {
                        val json = runCatching { HttpClients.gson.fromJson(http.body, JsonObject::class.java) }.getOrNull()
                            ?: return@cachedFetchTyped null
                        val results = json.getAsJsonArray("results") ?: JsonArray()
                        val defaultType = if (def.type == "series" || def.endpoint.contains("/tv")) "series" else null
                        val items = parseTmdbList(results, defaultType = defaultType).take(30)
                        val catalog = Catalog(
                            addonId = "tmdb-platform-${optId.ifBlank { normKey }}",
                            addonName = platformName,
                            id = def.id,
                            type = def.type,
                            name = def.title,
                            items = items,
                        )
                        HttpCacheEngine.RawFetchPayload(
                            body = HttpClients.gson.toJson(catalog),
                            etag = http.etag,
                            isEmptyPayload = items.isEmpty(),
                        )
                    }
                    else -> null
                }
            },
        ) ?: throw IllegalStateException("Failed to load ${def.title}")

        platformCategoryCache[cacheKey] = res.value
        return res.value
    }

    suspend fun fetchPlatformCategoriesProgressive(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
        forceRefresh: Boolean = false,
        maxConcurrency: Int = 3,
        onCategoryUpdate: (categoryId: String, result: Result<Catalog>) -> Unit,
    ) = coroutineScope {
        val defs = getPlatformCategoryDefs(platformName, category, platformId)
        val semaphore = Semaphore(maxConcurrency.coerceIn(1, 4))
        defs.map { def ->
            async {
                semaphore.withPermit {
                    val res = try {
                        Result.success(fetchPlatformCategoryRow(platformName, category, platformId, def, forceRefresh))
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Result.failure(e)
                    }
                    onCategoryUpdate(def.id, res)
                }
            }
        }.awaitAll()
    }

    private suspend fun fetchPlatformContentFromNetwork(
        normKey: String,
        optId: String,
        cat: String,
        platformName: String,
    ): List<Meta>? = coroutineScope {
        val config = platformConfigs[normKey] ?: platformConfigs[optId] ?: PlatformDiscoverConfig()
        val isAdult = config.includeAdult || cat == "adult" || normKey.contains("18+") || normKey.contains("adult")
        var items: List<Meta> = emptyList()
        var anySuccess = false

        try {
            if (!config.providerId.isNullOrBlank()) {
                val regionParam = config.region?.let { "&watch_region=$it" }.orEmpty()
                val movieDef = async {
                    HttpClients.getJson<JsonObject>(
                        "$TMDB_BASE/discover/movie?api_key=$apiKey&with_watch_providers=${enc(config.providerId)}$regionParam&sort_by=popularity.desc&page=1"
                    )
                }
                val tvDef = async {
                    HttpClients.getJson<JsonObject>(
                        "$TMDB_BASE/discover/tv?api_key=$apiKey&with_watch_providers=${enc(config.providerId)}$regionParam&sort_by=popularity.desc&page=1"
                    )
                }
                val m = movieDef.await()
                val t = tvDef.await()
                if (m != null || t != null) anySuccess = true
                items = interleaveResults(m, t)
            } else if (!config.companies.isNullOrBlank() || !config.networks.isNullOrBlank() || !config.keywords.isNullOrBlank()) {
                val adultParam = if (isAdult) "&include_adult=true" else ""
                val compParam = config.companies?.let { "&with_companies=${enc(it)}" }.orEmpty()
                val netParam = config.networks?.let { "&with_networks=${enc(it)}" }.orEmpty()
                val kwParam = config.keywords?.let { "&with_keywords=${enc(it)}" }.orEmpty()

                val movieDef = async {
                    HttpClients.getJson<JsonObject>(
                        "$TMDB_BASE/discover/movie?api_key=$apiKey$adultParam$compParam$kwParam&sort_by=popularity.desc&page=1"
                    )
                }
                val tvDef = async {
                    HttpClients.getJson<JsonObject>(
                        "$TMDB_BASE/discover/tv?api_key=$apiKey$adultParam$compParam$netParam$kwParam&sort_by=popularity.desc&page=1"
                    )
                }
                val m = movieDef.await()
                val t = tvDef.await()
                if (m != null || t != null) anySuccess = true
                items = interleaveResults(m, t)
            } else {
                val q = config.query ?: platformName
                val adultParam = if (isAdult) "&include_adult=true" else ""
                val searchRes = HttpClients.getJson<JsonObject>(
                    "$TMDB_BASE/search/multi?api_key=$apiKey&query=${enc(q)}$adultParam&page=1"
                )
                if (searchRes != null) anySuccess = true
                items = parseTmdbList(searchRes?.getAsJsonArray("results") ?: JsonArray())
            }

            if (items.size < 3) {
                if (isAdult) {
                    val mDef = async {
                        HttpClients.getJson<JsonObject>(
                            "$TMDB_BASE/discover/movie?api_key=$apiKey&with_keywords=${enc("256466|155477|298666")}&include_adult=true&sort_by=popularity.desc&page=1"
                        )
                    }
                    val tDef = async {
                        HttpClients.getJson<JsonObject>(
                            "$TMDB_BASE/discover/tv?api_key=$apiKey&with_keywords=${enc("256466|155477")}&include_adult=true&sort_by=popularity.desc&page=1"
                        )
                    }
                    val m = mDef.await()
                    val t = tDef.await()
                    if (m != null || t != null) anySuccess = true
                    items = interleaveResults(m, t)
                } else if (cat == "bd" || config.originalLanguage == "bn") {
                    val mDef = async {
                        HttpClients.getJson<JsonObject>(
                            "$TMDB_BASE/discover/movie?api_key=$apiKey&with_original_language=bn&sort_by=popularity.desc&page=1"
                        )
                    }
                    val tDef = async {
                        HttpClients.getJson<JsonObject>(
                            "$TMDB_BASE/discover/tv?api_key=$apiKey&with_original_language=bn&sort_by=popularity.desc&page=1"
                        )
                    }
                    val m = mDef.await()
                    val t = tDef.await()
                    if (m != null || t != null) anySuccess = true
                    items = interleaveResults(m, t)
                } else if (cat == "pk" || config.originalLanguage == "ur") {
                    val mDef = async {
                        HttpClients.getJson<JsonObject>(
                            "$TMDB_BASE/discover/movie?api_key=$apiKey&with_original_language=ur&sort_by=popularity.desc&page=1"
                        )
                    }
                    val tDef = async {
                        HttpClients.getJson<JsonObject>(
                            "$TMDB_BASE/discover/tv?api_key=$apiKey&with_original_language=ur&sort_by=popularity.desc&page=1"
                        )
                    }
                    val m = mDef.await()
                    val t = tDef.await()
                    if (m != null || t != null) anySuccess = true
                    items = interleaveResults(m, t)
                }
            }
        } catch (_: Exception) {
        }
        if (!anySuccess) return@coroutineScope null
        items.take(40)
    }

    suspend fun fetchMeta(type: String, rawId: String, forceRefresh: Boolean = false): Meta? {
        if (apiKey.isBlank()) return null
        val cacheKey = "tmdb|meta|$type|$rawId"
        if (!forceRefresh) {
            metaCache[cacheKey]?.let { return it }
        }
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val res = HttpCacheRepository.cachedFetchTyped<Meta>(
            key = cacheKey,
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "tmdb-native",
            forceRefresh = forceRefresh,
            timeoutMs = 7_000L,
            onRefreshed = { refreshed -> metaCache[cacheKey] = refreshed },
            fetcher = { _ ->
                val meta = fetchMetaFromNetwork(type, rawId) ?: return@cachedFetchTyped null
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(meta),
                    isEmptyPayload = false,
                )
            },
        )
        val value = res?.value
        if (value != null) {
            metaCache[cacheKey] = value
        }
        return value
    }

    private suspend fun fetchMetaFromNetwork(type: String, rawId: String): Meta? {
        val numericId = resolveNumericTmdbId(type, rawId) ?: return null
        val isTv = type == "series" || type == "tv"
        val endpoint = if (isTv) "tv" else "movie"
        val url = "$TMDB_BASE/$endpoint/$numericId?api_key=$apiKey&append_to_response=credits,external_ids"

        val data = HttpClients.getJson<JsonObject>(url) ?: return null
        val imdbId = data.getAsJsonObject("external_ids")?.str("imdb_id")

        val cast = data.getAsJsonObject("credits")?.getAsJsonArray("cast")
            ?.take(15)
            ?.mapNotNull { el ->
                val c = el.asJsonObject
                val name = c.str("name") ?: return@mapNotNull null
                CastMember(
                    name = name,
                    character = c.str("character"),
                    photo = c.str("profile_path")?.let { "https://image.tmdb.org/t/p/w185$it" },
                )
            }.orEmpty()

        val directors = data.getAsJsonObject("credits")?.getAsJsonArray("crew")
            ?.mapNotNull { el ->
                val c = el.asJsonObject
                if (c.str("job") == "Director") c.str("name") else null
            }.orEmpty()

        val genres = data.getAsJsonArray("genres")
            ?.mapNotNull { it.asJsonObject.str("name") }
            .orEmpty()

        val seasons = data.getAsJsonArray("seasons")
            ?.mapNotNull { el ->
                val s = el.asJsonObject
                val sNum = s.int("season_number") ?: return@mapNotNull null
                val epCount = s.int("episode_count") ?: 0
                if (sNum == 0 && epCount == 0) return@mapNotNull null
                Season(
                    seasonNumber = sNum,
                    name = s.str("name") ?: "Season $sNum",
                    episodeCount = epCount,
                    poster = s.str("poster_path")?.let { "https://image.tmdb.org/t/p/w300$it" },
                    airDate = s.str("air_date")?.take(4),
                )
            }.orEmpty()

        val release = data.str("release_date") ?: data.str("first_air_date") ?: ""
        val runtimeMins = data.int("runtime")
            ?: data.getAsJsonArray("episode_run_time")?.firstOrNull()?.asInt
        val vote = data.double("vote_average")

        return Meta(
            id = imdbId ?: "tmdb:$numericId",
            tmdbId = numericId,
            imdbId = imdbId,
            type = if (isTv) "series" else "movie",
            name = data.str("title") ?: data.str("name"),
            poster = data.str("poster_path")?.let { "https://image.tmdb.org/t/p/w500$it" },
            background = data.str("backdrop_path")?.let { "https://image.tmdb.org/t/p/original$it" },
            description = data.str("overview"),
            year = release.take(4),
            releaseInfo = release.take(4),
            runtime = runtimeMins?.let { "$it min" },
            imdbRating = vote?.takeIf { it > 0.0 }?.let { String.format("%.1f", it) },
            genres = genres,
            cast = cast,
            director = directors,
            seasons = seasons,
            totalSeasons = data.int("number_of_seasons") ?: seasons.size,
            totalEpisodes = data.int("number_of_episodes") ?: 0,
            isDocumentary = genres.any { it.equals("Documentary", true) },
        )
    }

    suspend fun fetchSimilar(type: String, rawId: String, forceRefresh: Boolean = false): List<Meta> = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope emptyList()
        val numericId = resolveNumericTmdbId(type, rawId) ?: return@coroutineScope emptyList()
        val isTv = type == "series" || type == "tv"
        val tmdbType = if (isTv) "tv" else "movie"
        val cacheKey = "tmdb|similar|$tmdbType|$numericId"
        if (!forceRefresh) {
            similarCache[cacheKey]?.let { return@coroutineScope it }
        }
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<Meta>>(
            key = cacheKey,
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "tmdb-native",
            forceRefresh = forceRefresh,
            onRefreshed = { refreshed -> if (refreshed.isNotEmpty()) similarCache[cacheKey] = refreshed },
            fetcher = { _ ->
                val recDef = async {
                    runCatching {
                        HttpClients.getJson<JsonObject>("$TMDB_BASE/$tmdbType/$numericId/recommendations?api_key=$apiKey")
                    }.getOrNull()
                }
                val simDef = async {
                    runCatching {
                        HttpClients.getJson<JsonObject>("$TMDB_BASE/$tmdbType/$numericId/similar?api_key=$apiKey")
                    }.getOrNull()
                }
                val recJson = recDef.await()
                val simJson = simDef.await()
                if (recJson == null && simJson == null) return@cachedFetchTyped null
                val combined = buildList {
                    recJson?.getAsJsonArray("results")?.let { addAll(parseTmdbList(it, defaultType = if (isTv) "series" else "movie")) }
                    simJson?.getAsJsonArray("results")?.let { addAll(parseTmdbList(it, defaultType = if (isTv) "series" else "movie")) }
                }.distinctBy { it.tmdbId ?: it.id }.take(24)
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(combined),
                    isEmptyPayload = combined.isEmpty(),
                )
            },
        )
        val items = cached?.value.orEmpty()
        if (items.isNotEmpty()) similarCache[cacheKey] = items
        items
    }

    suspend fun fetchPersonCredits(nameOrId: String, forceRefresh: Boolean = false): PersonCreditsResponse = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope PersonCreditsResponse()
        val clean = nameOrId.trim()
        if (clean.isBlank()) return@coroutineScope PersonCreditsResponse()

        val cacheKey = "tmdb|person|${clean.lowercase()}"
        if (!forceRefresh) {
            personCache[cacheKey]?.let { return@coroutineScope it }
        }
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCreditsFreshTtlMs(),
            staleMs = PrefsStore.getCreditsStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<PersonCreditsResponse>(
            key = cacheKey,
            kind = CacheKind.OTHER,
            ttl = ttl,
            addonId = "tmdb-credits",
            forceRefresh = forceRefresh,
            onRefreshed = { refreshed -> personCache[cacheKey] = refreshed },
            fetcher = { _ ->
                val personId: Int? = clean.toIntOrNull() ?: run {
                    val s = runCatching {
                        HttpClients.getJson<JsonObject>("$TMDB_BASE/search/person?api_key=$apiKey&query=${enc(clean)}")
                    }.getOrNull() ?: return@cachedFetchTyped null
                    s.getAsJsonArray("results")?.firstOrNull()?.asJsonObject?.int("id")
                }

                if (personId == null) {
                    return@cachedFetchTyped HttpCacheEngine.RawFetchPayload(
                        body = HttpClients.gson.toJson(PersonCreditsResponse()),
                        isEmptyPayload = true,
                    )
                }

                val detailDef = async {
                    runCatching { HttpClients.getJson<JsonObject>("$TMDB_BASE/person/$personId?api_key=$apiKey") }.getOrNull()
                }
                val creditsDef = async {
                    runCatching { HttpClients.getJson<JsonObject>("$TMDB_BASE/person/$personId/combined_credits?api_key=$apiKey") }.getOrNull()
                }

                val detail = detailDef.await()
                val creditsJson = creditsDef.await()
                if (detail == null && creditsJson == null) return@cachedFetchTyped null

                val person = detail?.let { p ->
                    PersonInfo(
                        id = p.int("id"),
                        name = p.str("name") ?: clean,
                        photo = p.str("profile_path")?.let { "https://image.tmdb.org/t/p/w500$it" },
                        biography = p.str("biography"),
                        birthday = p.str("birthday"),
                        placeOfBirth = p.str("place_of_birth"),
                        knownFor = p.str("known_for_department"),
                    )
                }

                val rawCast = creditsJson?.getAsJsonArray("cast") ?: JsonArray()
                val seen = HashSet<Int>()
                val scoredCast = rawCast.mapNotNull { el ->
                    val obj = el.asJsonObject
                    val id = obj.int("id") ?: return@mapNotNull null
                    val poster = obj.str("poster_path") ?: return@mapNotNull null
                    if (!seen.add(id)) return@mapNotNull null
                    val mediaType = obj.str("media_type")
                    val isTv = mediaType == "tv"
                    val voteCount = obj.int("vote_count") ?: 0
                    val release = obj.str("release_date") ?: obj.str("first_air_date") ?: ""
                    val vote = obj.double("vote_average")
                    val meta = Meta(
                        id = "tmdb:$id",
                        tmdbId = id,
                        type = if (isTv) "series" else "movie",
                        name = obj.str("title") ?: obj.str("name"),
                        poster = "https://image.tmdb.org/t/p/w500$poster",
                        background = obj.str("backdrop_path")?.let { "https://image.tmdb.org/t/p/w780$it" },
                        character = obj.str("character"),
                        year = release.take(4),
                        releaseInfo = release.take(4),
                        imdbRating = vote?.takeIf { it > 0.0 }?.let { String.format("%.1f", it) },
                        description = obj.str("overview"),
                    )
                    meta to voteCount
                }.sortedByDescending { it.second }.map { it.first }.take(40)

                val result = PersonCreditsResponse(person = person, cast = scoredCast)
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(result),
                    isEmptyPayload = result.cast.isEmpty() && result.person == null,
                )
            },
        )
        val result = cached?.value ?: PersonCreditsResponse()
        if (result.cast.isNotEmpty() || result.person != null) {
            personCache[cacheKey] = result
        }
        result
    }

    suspend fun fetchSeasonEpisodes(
        type: String,
        rawId: String,
        seasonNumber: Int,
        forceRefresh: Boolean = false,
    ): List<Episode> {
        if (apiKey.isBlank()) return emptyList()
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<Episode>>(
            key = "tmdb|episodes|$type|$rawId|$seasonNumber",
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "tmdb-native",
            forceRefresh = forceRefresh,
            fetcher = { _ ->
                val numericId = resolveNumericTmdbId(type, rawId) ?: return@cachedFetchTyped null
                val url = "$TMDB_BASE/tv/$numericId/season/$seasonNumber?api_key=$apiKey"
                val data = HttpClients.getJson<JsonObject>(url) ?: return@cachedFetchTyped null
                val eps = data.getAsJsonArray("episodes") ?: JsonArray()
                val baseImdb = rawId.takeIf { it.startsWith("tt") }
                    ?: metaCache["tmdb|meta|series|$rawId"]?.imdbId
                    ?: rawId
                val parsed = eps.mapNotNull { el ->
                    val e = el.asJsonObject
                    val epNum = e.int("episode_number") ?: return@mapNotNull null
                    val sNum = e.int("season_number") ?: seasonNumber
                    Episode(
                        id = "$baseImdb:$sNum:$epNum",
                        episodeNumber = epNum,
                        seasonNumber = sNum,
                        name = e.str("name") ?: "Episode $epNum",
                        overview = e.str("overview") ?: "",
                        stillPath = e.str("still_path")?.let { "https://image.tmdb.org/t/p/w500$it" },
                        airDate = e.str("air_date") ?: "",
                        runtime = e.int("runtime"),
                    )
                }
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(parsed),
                    isEmptyPayload = parsed.isEmpty(),
                )
            },
        )
        return cached?.value.orEmpty()
    }

    suspend fun search(query: String): List<Meta> {
        if (apiKey.isBlank()) return emptyList()
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return emptyList()
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<List<Meta>>(
            key = "tmdb|search|${cleanQ.lowercase()}",
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "tmdb-native",
            fetcher = { _ ->
                val url = "$TMDB_BASE/search/multi?api_key=$apiKey&query=${enc(cleanQ)}"
                val data = HttpClients.getJson<JsonObject>(url) ?: return@cachedFetchTyped null
                val results = data.getAsJsonArray("results") ?: JsonArray()
                val parsed = parseTmdbList(results)
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(parsed),
                    isEmptyPayload = parsed.isEmpty(),
                )
            },
        )
        return cached?.value.orEmpty()
    }

    suspend fun fetchTrailerYouTubeKey(
        type: String,
        rawId: String,
        title: String?,
        year: String?,
        forceRefresh: Boolean = false,
    ): ResolvedTrailer? {
        if (apiKey.isBlank()) return null
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getTrailerFreshTtlMs(),
            staleMs = PrefsStore.getTrailerStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<ResolvedTrailer>(
            key = "tmdb|trailer|$type|$rawId|${title.orEmpty().trim().lowercase()}|${year.orEmpty().take(4)}",
            kind = CacheKind.OTHER,
            ttl = ttl,
            addonId = "tmdb-trailer",
            forceRefresh = forceRefresh,
            fetcher = { _ ->
                val isTv = type.equals("series", true) || type.equals("tv", true)
                val tmdbType = if (isTv) "tv" else "movie"
                var numericId = resolveNumericTmdbId(type, rawId)
                if (numericId == null && !title.isNullOrBlank()) {
                    val cleanTitle = title.trim()
                    val y = year?.take(4)?.takeIf { it.length == 4 }
                    val yearParam = if (y != null) {
                        if (isTv) "&first_air_date_year=$y" else "&year=$y"
                    } else ""
                    val searchUrl = "$TMDB_BASE/search/$tmdbType?api_key=$apiKey&query=${enc(cleanTitle)}$yearParam"
                    val (sOk, _, sBody) = HttpClients.timedGetString(searchUrl)
                    if (sOk && !sBody.isNullOrBlank()) {
                        val sObj = runCatching { HttpClients.gson.fromJson(sBody, JsonObject::class.java) }.getOrNull()
                        numericId = sObj?.getAsJsonArray("results")?.firstOrNull()?.asJsonObject?.int("id")
                    }
                }
                if (numericId == null) return@cachedFetchTyped null

                val videosUrl = "$TMDB_BASE/$tmdbType/$numericId/videos?api_key=$apiKey"
                val (ok, elapsed, body) = HttpClients.timedGetString(videosUrl)
                if (!ok || body.isNullOrBlank()) {
                    AppLogger.trailer("TMDB videos failed type=$tmdbType tmdbId=$numericId (${elapsed}ms)")
                    return@cachedFetchTyped null
                }

                val root = runCatching { HttpClients.gson.fromJson(body, JsonObject::class.java) }.getOrNull()
                    ?: return@cachedFetchTyped null
                val results = root.getAsJsonArray("results") ?: return@cachedFetchTyped null
                val candidates = results.mapNotNull { el ->
                    val obj = el.asJsonObject
                    val site = obj.str("site").orEmpty()
                    val key = obj.str("key").orEmpty()
                    if (!site.equals("YouTube", ignoreCase = true) || key.isBlank()) return@mapNotNull null
                    val vType = obj.str("type").orEmpty()
                    val vName = obj.str("name").orEmpty()
                    val official = runCatching { obj.get("official")?.takeIf { !it.isJsonNull }?.asBoolean == true }.getOrDefault(false)
                    val lang = obj.str("iso_639_1").orEmpty()
                    val lowerName = vName.lowercase()
                    if (lowerName.contains("reaction") || lowerName.contains("parody") || lowerName.contains("fan made")) {
                        return@mapNotNull null
                    }
                    var score = 0
                    when {
                        vType.equals("Trailer", ignoreCase = true) -> score += 40
                        vType.equals("Teaser", ignoreCase = true) -> score += 20
                        vType.equals("Clip", ignoreCase = true) -> score += 5
                    }
                    if (official) score += 25
                    if (lowerName.contains("official trailer")) score += 15
                    if (lang.equals("en", ignoreCase = true)) score += 5
                    Triple(key, vName.ifBlank { "${title.orEmpty()} Official Trailer".trim() }, score)
                }
                val best = candidates.maxByOrNull { it.third } ?: return@cachedFetchTyped null
                AppLogger.trailer("TMDB fallback hit ytId=${best.first} type=$tmdbType tmdbId=$numericId (${elapsed}ms)")
                val resolved = ResolvedTrailer(
                    ytId = best.first,
                    title = best.second,
                    streamUrl = null,
                )
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(resolved),
                    isEmptyPayload = false,
                )
            },
        )
        return cached?.value
    }

    private fun interleaveResults(movieJson: JsonObject?, tvJson: JsonObject?): List<Meta> {
        val mItems = parseTmdbList(movieJson?.getAsJsonArray("results") ?: JsonArray(), defaultType = "movie")
        val tItems = parseTmdbList(tvJson?.getAsJsonArray("results") ?: JsonArray(), defaultType = "series")
        val combined = mutableListOf<Meta>()
        val maxLen = maxOf(mItems.size, tItems.size)
        for (i in 0 until maxLen) {
            if (i < mItems.size) combined.add(mItems[i])
            if (i < tItems.size) combined.add(tItems[i])
        }
        return combined
    }

    private fun parseTmdbList(results: JsonArray, defaultType: String? = null): List<Meta> {
        return results.mapNotNull { el ->
            val obj = el.asJsonObject
            val mediaType = obj.str("media_type")
            if (defaultType == null && mediaType != "movie" && mediaType != "tv") return@mapNotNull null
            val posterPath = obj.str("poster_path")
            val backdropPath = obj.str("backdrop_path")
            if (posterPath == null && backdropPath == null) return@mapNotNull null
            val id = obj.int("id") ?: return@mapNotNull null
            val release = obj.str("release_date") ?: obj.str("first_air_date") ?: ""
            val vote = obj.double("vote_average")
            val genreIds = obj.getAsJsonArray("genre_ids")?.mapNotNull { g ->
                runCatching { g.asInt }.getOrNull()
            }.orEmpty()
            val resolvedType = when {
                mediaType == "tv" -> "series"
                mediaType == "movie" -> "movie"
                defaultType != null -> defaultType
                obj.str("first_air_date") != null -> "series"
                else -> "movie"
            }
            Meta(
                id = "tmdb:$id",
                tmdbId = id,
                type = resolvedType,
                name = obj.str("title") ?: obj.str("name") ?: "Untitled",
                poster = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" }
                    ?: backdropPath?.let { "https://image.tmdb.org/t/p/w500$it" },
                background = backdropPath?.let { "https://image.tmdb.org/t/p/original$it" }
                    ?: posterPath?.let { "https://image.tmdb.org/t/p/original$it" },
                description = obj.str("overview"),
                year = release.take(4),
                releaseInfo = release.take(4),
                imdbRating = vote?.takeIf { it > 0.0 }?.let { String.format("%.1f", it) },
                isDocumentary = genreIds.contains(99),
            )
        }
    }

    private suspend fun resolveNumericTmdbId(type: String, rawId: String): Int? {
        val clean = rawId.removePrefix("tmdb:").removePrefix("imdb:").substringBefore(":")
        clean.toIntOrNull()?.let { return it }

        if (clean.startsWith("tt")) {
            if (apiKey.isBlank()) return null
            val url = "$TMDB_BASE/find/$clean?api_key=$apiKey&external_source=imdb_id"
            val data = HttpClients.getJson<JsonObject>(url) ?: return null
            val key = if (type == "series" || type == "tv") "tv_results" else "movie_results"
            val primary = data.getAsJsonArray(key)?.firstOrNull()?.asJsonObject?.int("id")
            if (primary != null) return primary
            val fallbackKey = if (key == "tv_results") "movie_results" else "tv_results"
            return data.getAsJsonArray(fallbackKey)?.firstOrNull()?.asJsonObject?.int("id")
        }
        return null
    }

    private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        runCatching { get(key)?.takeIf { !it.isJsonNull }?.asInt }.getOrNull()

    private fun JsonObject.double(key: String): Double? =
        runCatching { get(key)?.takeIf { !it.isJsonNull }?.asDouble }.getOrNull()

    companion object {
        private const val TMDB_BASE = "https://api.themoviedb.org/3"
    }
}
