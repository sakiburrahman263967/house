package com.sakib.mymoviehouse.data.remote

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PersonCreditsResponse
import com.sakib.mymoviehouse.data.model.PersonInfo
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct on-device TMDB v3 client using OkHttp + Gson (zero external backend).
 * Matches backend/tmdb.js 1:1: all 13 built-in TMDB catalogs + all 48 streaming platform configs.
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

    private val metaCache = ConcurrentHashMap<String, Meta>()
    private val similarCache = ConcurrentHashMap<String, List<Meta>>()
    private val platformCache = ConcurrentHashMap<String, List<Meta>>()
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

    suspend fun fetchCatalogById(catalogId: String, page: Int = 1): List<Meta> {
        val def = catalogDefs.firstOrNull { it.id == catalogId } ?: return emptyList()
        return fetchCatalogDef(def, page)?.items.orEmpty()
    }

    suspend fun fetchHomeCatalogs(): List<Catalog> = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope emptyList()
        catalogDefs.map { def ->
            async { fetchCatalogDef(def, 1) }
        }.awaitAll().filterNotNull()
    }

    suspend fun discoverForCloudStream(isTv: Boolean, queryParams: String): List<Meta> {
        if (apiKey.isBlank()) return emptyList()
        val cacheKey = "$isTv:$queryParams:$apiKey"
        PersistentApiCache.getTyped<List<Meta>>(NS_TMDB_CATALOG, cacheKey)?.let {
            if (it.value.isNotEmpty()) return it.value
        }
        return try {
            val media = if (isTv) "tv" else "movie"
            val url = "$TMDB_BASE/discover/$media?$queryParams&api_key=$apiKey"
            val json = HttpClients.getJson<JsonObject>(url) ?: return emptyList()
            val results = json.getAsJsonArray("results") ?: JsonArray()
            val parsed = parseTmdbList(results, defaultType = if (isTv) "series" else "movie")
            if (parsed.isNotEmpty()) {
                PersistentApiCache.put(NS_TMDB_CATALOG, cacheKey, parsed, TTL_6H)
            }
            parsed
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun fetchCatalogDef(def: TmdbCatalogDef, page: Int): Catalog? {
        if (apiKey.isBlank()) return null
        val cacheKey = "${def.id}:$page:$apiKey"
        PersistentApiCache.get(NS_TMDB_CATALOG, cacheKey, Catalog::class.java)?.let {
            if (it.value.safeItems.isNotEmpty()) return it.value
        }
        return try {
            val sep = if (def.path.contains("?")) "&" else "?"
            val url = "$TMDB_BASE${def.path}${sep}api_key=$apiKey&page=${page.coerceAtLeast(1)}"
            val json = HttpClients.getJson<JsonObject>(url) ?: return null
            val results = json.getAsJsonArray("results") ?: JsonArray()
            val defaultType = if (def.type == "series" || def.path.contains("/tv")) "series" else "movie"
            val items = parseTmdbList(results, defaultType = defaultType)
            if (items.isEmpty()) null
            else Catalog(
                addonId = "tmdb-native",
                addonName = "TMDB",
                id = def.id,
                type = def.type,
                name = def.name,
                items = items,
            ).also {
                PersistentApiCache.put(NS_TMDB_CATALOG, cacheKey, it, TTL_6H)
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchPlatformContent(
        platformName: String,
        category: String? = null,
        platformId: String? = null,
    ): List<Meta> = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope emptyList()
        val normKey = platformName.lowercase().trim()
        val optId = platformId.orEmpty().lowercase().trim()
        val cat = category.orEmpty().lowercase().trim()
        val cacheKey = "$normKey|$optId|$cat|$apiKey"
        platformCache[cacheKey]?.let { return@coroutineScope it }
        PersistentApiCache.getTyped<List<Meta>>(NS_TMDB_PLATFORM, cacheKey)?.let { cached ->
            if (cached.value.isNotEmpty()) {
                platformCache[cacheKey] = cached.value
                return@coroutineScope cached.value
            }
        }

        val config = platformConfigs[normKey] ?: platformConfigs[optId] ?: PlatformDiscoverConfig()
        val isAdult = config.includeAdult || cat == "adult" || normKey.contains("18+") || normKey.contains("adult")
        var items: List<Meta> = emptyList()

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
                items = interleaveResults(movieDef.await(), tvDef.await())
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
                items = interleaveResults(movieDef.await(), tvDef.await())
            } else {
                val q = config.query ?: platformName
                val adultParam = if (isAdult) "&include_adult=true" else ""
                val searchRes = HttpClients.getJson<JsonObject>(
                    "$TMDB_BASE/search/multi?api_key=$apiKey&query=${enc(q)}$adultParam&page=1"
                )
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
                    items = interleaveResults(mDef.await(), tDef.await())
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
                    items = interleaveResults(mDef.await(), tDef.await())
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
                    items = interleaveResults(mDef.await(), tDef.await())
                }
            }
        } catch (_: Exception) {
        }

        val finalItems = items.take(40)
        if (finalItems.isNotEmpty()) {
            platformCache[cacheKey] = finalItems
            PersistentApiCache.put(NS_TMDB_PLATFORM, cacheKey, finalItems, TTL_12H)
        }
        finalItems
    }

    suspend fun fetchMeta(type: String, rawId: String): Meta? {
        if (apiKey.isBlank()) return null
        val cacheKey = "$type:$rawId:$apiKey"
        metaCache[cacheKey]?.let { return it }
        PersistentApiCache.get(NS_TMDB_META, cacheKey, Meta::class.java)?.let { cached ->
            metaCache[cacheKey] = cached.value
            return cached.value
        }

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

        val meta = Meta(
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
        metaCache[cacheKey] = meta
        PersistentApiCache.put(NS_TMDB_META, cacheKey, meta, TTL_24H)
        return meta
    }

    suspend fun fetchSimilar(type: String, rawId: String): List<Meta> = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope emptyList()
        val numericId = resolveNumericTmdbId(type, rawId) ?: return@coroutineScope emptyList()
        val isTv = type == "series" || type == "tv"
        val tmdbType = if (isTv) "tv" else "movie"
        val cacheKey = "$tmdbType:$numericId:$apiKey"
        similarCache[cacheKey]?.let { return@coroutineScope it }
        PersistentApiCache.getTyped<List<Meta>>(NS_TMDB_SIMILAR, cacheKey)?.let { cached ->
            if (cached.value.isNotEmpty()) {
                similarCache[cacheKey] = cached.value
                return@coroutineScope cached.value
            }
        }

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

        val combined = buildList {
            recDef.await()?.getAsJsonArray("results")?.let { addAll(parseTmdbList(it, defaultType = if (isTv) "series" else "movie")) }
            simDef.await()?.getAsJsonArray("results")?.let { addAll(parseTmdbList(it, defaultType = if (isTv) "series" else "movie")) }
        }.distinctBy { it.tmdbId ?: it.id }.take(24)

        if (combined.isNotEmpty()) {
            similarCache[cacheKey] = combined
            PersistentApiCache.put(NS_TMDB_SIMILAR, cacheKey, combined, TTL_24H)
        }
        combined
    }

    suspend fun fetchPersonCredits(nameOrId: String): PersonCreditsResponse = coroutineScope {
        if (apiKey.isBlank()) return@coroutineScope PersonCreditsResponse()
        val clean = nameOrId.trim()
        if (clean.isBlank()) return@coroutineScope PersonCreditsResponse()

        val cacheKey = "$clean:$apiKey"
        personCache[cacheKey]?.let { return@coroutineScope it }
        PersistentApiCache.get(NS_TMDB_PERSON, cacheKey, PersonCreditsResponse::class.java)?.let { cached ->
            personCache[cacheKey] = cached.value
            return@coroutineScope cached.value
        }

        val personId: Int? = clean.toIntOrNull() ?: run {
            val s = runCatching {
                HttpClients.getJson<JsonObject>("$TMDB_BASE/search/person?api_key=$apiKey&query=${enc(clean)}")
            }.getOrNull()
            s?.getAsJsonArray("results")?.firstOrNull()?.asJsonObject?.int("id")
        }

        if (personId == null) return@coroutineScope PersonCreditsResponse()

        val detailDef = async {
            runCatching { HttpClients.getJson<JsonObject>("$TMDB_BASE/person/$personId?api_key=$apiKey") }.getOrNull()
        }
        val creditsDef = async {
            runCatching { HttpClients.getJson<JsonObject>("$TMDB_BASE/person/$personId/combined_credits?api_key=$apiKey") }.getOrNull()
        }

        val detail = detailDef.await()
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

        val rawCast = creditsDef.await()?.getAsJsonArray("cast") ?: JsonArray()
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
        personCache[cacheKey] = result
        PersistentApiCache.put(NS_TMDB_PERSON, cacheKey, result, TTL_24H)
        result
    }

    suspend fun fetchSeasonEpisodes(type: String, rawId: String, seasonNumber: Int): List<Episode> {
        if (apiKey.isBlank()) return emptyList()
        val cacheKey = "$type:$rawId:$seasonNumber:$apiKey"
        PersistentApiCache.getTyped<List<Episode>>(NS_TMDB_EPISODES, cacheKey)?.let { cached ->
            if (cached.value.isNotEmpty()) return cached.value
        }
        val numericId = resolveNumericTmdbId(type, rawId) ?: return emptyList()
        val url = "$TMDB_BASE/tv/$numericId/season/$seasonNumber?api_key=$apiKey"
        val data = HttpClients.getJson<JsonObject>(url) ?: return emptyList()
        val eps = data.getAsJsonArray("episodes") ?: return emptyList()
        val baseImdb = rawId.takeIf { it.startsWith("tt") }
            ?: metaCache["series:$rawId:$apiKey"]?.imdbId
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
        if (parsed.isNotEmpty()) {
            PersistentApiCache.put(NS_TMDB_EPISODES, cacheKey, parsed, TTL_12H)
        }
        return parsed
    }

    suspend fun search(query: String): List<Meta> {
        if (apiKey.isBlank()) return emptyList()
        val cleanQ = query.trim()
        val cacheKey = "${cleanQ.lowercase()}:$apiKey"
        PersistentApiCache.getTyped<List<Meta>>(NS_TMDB_SEARCH, cacheKey)?.let { cached ->
            if (cached.value.isNotEmpty()) return cached.value
        }
        val url = "$TMDB_BASE/search/multi?api_key=$apiKey&query=${enc(cleanQ)}"
        val data = HttpClients.getJson<JsonObject>(url) ?: return emptyList()
        val results = data.getAsJsonArray("results") ?: return emptyList()
        val parsed = parseTmdbList(results)
        if (parsed.isNotEmpty()) {
            PersistentApiCache.put(NS_TMDB_SEARCH, cacheKey, parsed, TTL_1H)
        }
        return parsed
    }

    suspend fun fetchTrailerYouTubeKey(
        type: String,
        rawId: String,
        title: String?,
        year: String?,
    ): ResolvedTrailer? {
        if (apiKey.isBlank()) return null
        val trailerKey = "$type:$rawId:${title.orEmpty().trim().lowercase()}:${year.orEmpty().take(4)}:$apiKey"
        PersistentApiCache.get(NS_TMDB_TRAILER, trailerKey, ResolvedTrailer::class.java)?.let {
            return it.value
        }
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
        if (numericId == null) return null

        val videosUrl = "$TMDB_BASE/$tmdbType/$numericId/videos?api_key=$apiKey"
        val (ok, elapsed, body) = HttpClients.timedGetString(videosUrl)
        if (!ok || body.isNullOrBlank()) {
            AppLogger.trailer("TMDB videos failed status=$body type=$tmdbType tmdbId=$numericId (${elapsed}ms)")
            return null
        }

        val root = runCatching { HttpClients.gson.fromJson(body, JsonObject::class.java) }.getOrNull()
            ?: return null
        val results = root.getAsJsonArray("results") ?: return null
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
        val best = candidates.maxByOrNull { it.third } ?: return null
        AppLogger.trailer("TMDB fallback hit ytId=${best.first} type=$tmdbType tmdbId=$numericId (${elapsed}ms)")
        return ResolvedTrailer(
            ytId = best.first,
            title = best.second,
            streamUrl = null,
        ).also {
            PersistentApiCache.put(NS_TMDB_TRAILER, trailerKey, it, TTL_7D)
        }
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
        private const val NS_TMDB_CATALOG = "tmdb_catalog"
        private const val NS_TMDB_PLATFORM = "tmdb_platform"
        private const val NS_TMDB_META = "tmdb_meta"
        private const val NS_TMDB_SIMILAR = "tmdb_similar"
        private const val NS_TMDB_PERSON = "tmdb_person"
        private const val NS_TMDB_EPISODES = "tmdb_episodes"
        private const val NS_TMDB_SEARCH = "tmdb_search"
        private const val NS_TMDB_TRAILER = "tmdb_trailer"
        private const val TTL_1H = 60L * 60L * 1000L
        private const val TTL_6H = 6L * 60L * 60L * 1000L
        private const val TTL_12H = 12L * 60L * 60L * 1000L
        private const val TTL_24H = 24L * 60L * 60L * 1000L
        private const val TTL_7D = 7L * 24L * 60L * 60L * 1000L
    }
}
