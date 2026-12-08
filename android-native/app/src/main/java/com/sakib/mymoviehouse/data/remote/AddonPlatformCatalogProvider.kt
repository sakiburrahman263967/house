package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.CacheKind
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.Meta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Addon-driven (0 API keys) catalog & streaming-platform provider.
 * Uses enabled Stremio/Nuvio addons + CloudStream catalogs first, falling back to
 * public Stremio Cinemeta catalogs (no API key required) and optionally enriching
 * with TMDB only when the user manually enters a TMDB API key in Settings.
 */
object AddonPlatformCatalogProvider {

    private val client = StremioAddonClient()

    private val cinemetaAddon = AddonConfig(
        id = "cinemeta",
        name = "Cinemeta",
        manifestUrl = "https://v3-cinemeta.strem.io/manifest.json",
        enabled = true,
        builtin = true,
    )

    private val preferredCatalogAddonIds = listOf(
        "cinemeta",
        "streaming-catalogs-plus",
        "aiometadata",
        "hoichoi-omni",
        "dhakastremio",
        "dstremio",
        "cstremio",
        "bangla-streams",
    )

    private val subtitleOrUtilityAddonIds = setOf(
        "opensubtitles-v3",
        "gtsubs-translate",
        "subdl",
        "anysubs",
        "subsource",
        "community-subtitles",
        "youtubio",
    )

    private val adultAddonKeywords = listOf(
        "roxxy", "porn", "onlyporn", "tb-adult", "hentai", "onlyfans", "xxx", "nsfw", "18+"
    )

    private val platformAliases: Map<String, List<String>> = mapOf(
        "hbo" to listOf("hbo", "max", "warner", "dc"),
        "netflix" to listOf("netflix", "nflx"),
        "prime" to listOf("prime", "amazon"),
        "amazon" to listOf("prime", "amazon"),
        "disney" to listOf("disney", "marvel", "pixar", "star wars"),
        "apple" to listOf("apple"),
        "hulu" to listOf("hulu"),
        "paramount" to listOf("paramount", "showtime"),
        "peacock" to listOf("peacock", "nbc"),
        "ytpremium" to listOf("youtube"),
        "jiohotstar" to listOf("hotstar", "jiohotstar", "jio", "hindi"),
        "sonyliv" to listOf("sonyliv", "sony", "hindi"),
        "zee5" to listOf("zee5", "zee", "hindi"),
        "hoichoi-in" to listOf("hoichoi", "bengali", "bangla"),
        "hoichoi-bd" to listOf("hoichoi", "bengali", "bangla"),
        "aha" to listOf("aha", "telugu"),
        "sunnxt" to listOf("sun", "tamil"),
        "mxplayer" to listOf("mx", "hindi"),
        "lionsgate" to listOf("lionsgate"),
        "manorama" to listOf("manorama", "malayalam"),
        "erosnow" to listOf("eros", "bollywood", "hindi"),
        "chorki" to listOf("chorki", "bengali", "bangla"),
        "bongobd" to listOf("bongo", "bengali", "bangla"),
        "bioscope" to listOf("bioscope", "bengali", "bangla"),
        "toffee" to listOf("toffee", "bengali", "bangla"),
        "binge" to listOf("binge", "bengali", "bangla"),
        "tamasha" to listOf("tamasha", "urdu", "pakistan"),
        "tapmad" to listOf("tapmad", "pakistan"),
        "urduflix" to listOf("urduflix", "urdu"),
        "ullu" to listOf("ullu", "hindi"),
        "altt" to listOf("altbalaji", "altt", "hindi"),
        "vivamax" to listOf("vivamax", "tagalog"),
        "crunchyroll" to listOf("crunchyroll", "anime"),
    )

    private fun isAdultAddon(addon: AddonConfig): Boolean {
        val hay = "${addon.id} ${addon.name}".lowercase()
        return adultAddonKeywords.any { hay.contains(it) }
    }

    private fun selectCatalogCapableAddons(
        includeAdult: Boolean = false,
        maxCount: Int = 4,
    ): List<AddonConfig> {
        val enabled = LocalSourcesStore.getAddons().filter { addon ->
            addon.enabled &&
                addon.id !in subtitleOrUtilityAddonIds &&
                (includeAdult || !isAdultAddon(addon))
        }
        val prioritized = enabled.sortedBy { addon ->
            val idx = preferredCatalogAddonIds.indexOf(addon.id)
            if (idx >= 0) idx else 100
        }
        return prioritized.take(maxCount)
    }

    suspend fun fetchTrendingCatalogsForHero(forceRefresh: Boolean = false): List<Catalog> = coroutineScope {
        val catalogAddons = selectCatalogCapableAddons(includeAdult = false, maxCount = 4)
        val cinemetaSource = catalogAddons.firstOrNull { it.id == "cinemeta" } ?: cinemetaAddon
        val cinemetaLatestMovies = async {
            runCatching { client.fetchCatalogItems(cinemetaSource, "movie", "year", forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
        }
        val cinemetaLatestSeries = async {
            runCatching { client.fetchCatalogItems(cinemetaSource, "series", "year", forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
        }
        val cinemetaMovies = async {
            runCatching { client.fetchCatalogItems(cinemetaSource, "movie", "top", forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
        }
        val cinemetaSeries = async {
            runCatching { client.fetchCatalogItems(cinemetaSource, "series", "top", forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
        }
        val extraAddonRows = catalogAddons
            .filter { it.id != "cinemeta" }
            .take(3)
            .map { addon ->
                async {
                    val manifest = runCatching { client.fetchManifest(addon, forceRefresh = forceRefresh) }.getOrNull()
                        ?: return@async emptyList()
                    val trendingDefs = manifest.safeCatalogs
                        .filter { !it.hasRequiredExtra }
                        .filterNot { it.isAdult }
                        .sortedByDescending { cat ->
                            val hay = "${cat.id} ${cat.name}".lowercase()
                            when {
                                hay.contains("trending") || hay.contains("featured") || hay.contains("popular") || hay == "top" -> 2
                                else -> 1
                            }
                        }
                        .take(2)
                    trendingDefs.map { cat ->
                        async {
                            val items = runCatching {
                                client.fetchCatalogItems(addon, cat.type, cat.id, forceRefresh = forceRefresh)
                            }.getOrDefault(emptyList()).take(20)
                            cat.copy(
                                addonId = addon.id,
                                addonName = manifest.name?.takeIf { it.isNotBlank() } ?: addon.name,
                                sourceType = "stremio",
                                items = items,
                            )
                        }
                    }.awaitAll().filter { it.safeItems.isNotEmpty() && !it.isAdult }
                }
            }

        val rows = buildList {
            val lm = cinemetaLatestMovies.await().take(20)
            if (lm.isNotEmpty()) {
                add(
                    Catalog(
                        addonId = "cinemeta",
                        addonName = "Cinemeta",
                        groupName = "Cinemeta",
                        sourceType = "stremio",
                        id = "year",
                        type = "movie",
                        name = "Latest Movies",
                        items = lm,
                    )
                )
            }
            val ls = cinemetaLatestSeries.await().take(20)
            if (ls.isNotEmpty()) {
                add(
                    Catalog(
                        addonId = "cinemeta",
                        addonName = "Cinemeta",
                        groupName = "Cinemeta",
                        sourceType = "stremio",
                        id = "year",
                        type = "series",
                        name = "Latest Series",
                        items = ls,
                    )
                )
            }
            val m = cinemetaMovies.await().take(20)
            if (m.isNotEmpty()) {
                add(
                    Catalog(
                        addonId = "cinemeta",
                        addonName = "Cinemeta",
                        groupName = "Cinemeta",
                        sourceType = "stremio",
                        id = "top",
                        type = "movie",
                        name = "Trending Movies",
                        items = m,
                    )
                )
            }
            val s = cinemetaSeries.await().take(20)
            if (s.isNotEmpty()) {
                add(
                    Catalog(
                        addonId = "cinemeta",
                        addonName = "Cinemeta",
                        groupName = "Cinemeta",
                        sourceType = "stremio",
                        id = "top",
                        type = "series",
                        name = "Trending Series",
                        items = s,
                    )
                )
            }
            addAll(extraAddonRows.awaitAll().flatten())
        }.distinctBy { it.catalogKey }

        if (rows.any { r -> r.safeItems.any { !it.bestBackdrop.isNullOrBlank() } }) {
            return@coroutineScope rows
        }

        // CloudStream / MovieBox / Dramachi zero-key fallback if Stremio/Cinemeta unreachable
        val mbItems = if (LocalSourcesStore.isDirectProviderEnabled(LocalSourcesStore.PROVIDER_MOVIEBOX)) {
            runCatching { MovieBoxDramachiClient.searchMovieBox("top") }.getOrDefault(emptyList())
        } else emptyList()
        if (mbItems.isNotEmpty()) {
            return@coroutineScope rows + Catalog(
                addonId = "direct-moviebox",
                addonName = "MovieBox",
                sourceType = "direct",
                id = "trending",
                type = "movie",
                name = "Featured",
                items = mbItems.take(15),
            )
        }
        rows
    }

    suspend fun fetchPlatformCategoriesProgressive(
        platformName: String,
        category: String?,
        platformId: String?,
        tmdbClient: TmdbClient,
        forceRefresh: Boolean = false,
        maxConcurrency: Int = 3,
        onCategoryUpdate: (categoryId: String, result: Result<Catalog>) -> Unit,
    ) = coroutineScope {
        val defs = tmdbClient.getPlatformCategoryDefs(platformName, category, platformId)
        val hasTmdbKey = PrefsStore.getTmdbApiKey().isNotBlank()
        val addonPool = collectPlatformPoolFromAddons(platformName, category, platformId, forceRefresh)

        val semaphore = Semaphore(maxConcurrency.coerceIn(1, 4))
        defs.map { def ->
            async {
                semaphore.withPermit {
                    val res = try {
                        Result.success(
                            fetchSinglePlatformCategoryRow(
                                platformName = platformName,
                                category = category,
                                platformId = platformId,
                                def = def,
                                tmdbClient = tmdbClient,
                                hasTmdbKey = hasTmdbKey,
                                addonPool = addonPool,
                                forceRefresh = forceRefresh,
                            )
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Result.failure(e)
                    }
                    onCategoryUpdate(def.id, res)
                }
            }
        }.awaitAll()
    }

    suspend fun fetchSinglePlatformCategoryRow(
        platformName: String,
        category: String?,
        platformId: String?,
        def: TmdbClient.PlatformCategoryDef,
        tmdbClient: TmdbClient,
        hasTmdbKey: Boolean = PrefsStore.getTmdbApiKey().isNotBlank(),
        addonPool: List<Meta>? = null,
        forceRefresh: Boolean = false,
    ): Catalog {
        if (hasTmdbKey) {
            val tmdbRes = runCatching {
                tmdbClient.fetchPlatformCategoryRow(platformName, category, platformId, def, forceRefresh)
            }.getOrNull()
            if (tmdbRes != null && tmdbRes.safeItems.isNotEmpty()) {
                return tmdbRes
            }
        }

        val normKey = platformName.lowercase().trim()
        val optId = platformId.orEmpty().lowercase().trim()
        val cat = category.orEmpty().lowercase().trim()
        val cacheKey = "addon_plat_cat|$normKey|$optId|$cat|${def.id}"
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val cached = HttpCacheRepository.cachedFetchTyped<Catalog>(
            key = cacheKey,
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "addon-platform",
            forceRefresh = forceRefresh,
            fetcher = { _ ->
                val pool = addonPool ?: collectPlatformPoolFromAddons(platformName, category, platformId, forceRefresh)
                val items = resolveItemsForCategoryDef(def, platformName, category, platformId, pool, forceRefresh)
                val catalog = Catalog(
                    addonId = "addon-platform-${optId.ifBlank { normKey }}",
                    addonName = platformName,
                    id = def.id,
                    type = def.type,
                    name = def.title,
                    items = items,
                )
                HttpCacheEngine.RawFetchPayload(
                    body = HttpClients.gson.toJson(catalog),
                    isEmptyPayload = items.isEmpty(),
                )
            },
        )
        return cached?.value ?: Catalog(
            addonId = "addon-platform-${optId.ifBlank { normKey }}",
            addonName = platformName,
            id = def.id,
            type = def.type,
            name = def.title,
            items = emptyList(),
        )
    }

    private suspend fun collectPlatformPoolFromAddons(
        platformName: String,
        category: String?,
        platformId: String?,
        forceRefresh: Boolean,
    ): List<Meta> = coroutineScope {
        if (AdultPlatformCatalogHelper.isAdultPlatformRequest(platformName, category, platformId)) {
            return@coroutineScope AdultPlatformCatalogHelper.fetchAdultPlatformPool(
                platformName = platformName,
                platformId = platformId,
                client = client,
                tmdbClient = TmdbClient(),
                forceRefresh = forceRefresh,
            )
        }
        val isAdultPlatform = category.equals("adult", true)
        val catalogAddons = selectCatalogCapableAddons(includeAdult = isAdultPlatform, maxCount = 4)
        val tokens = buildSet {
            add(platformName.lowercase().trim())
            platformId?.lowercase()?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            platformAliases[platformId.orEmpty().lowercase()]?.let { addAll(it) }
            platformAliases[platformName.lowercase().trim()]?.let { addAll(it) }
        }

        val matchingAddonItems = async {
            if (catalogAddons.isEmpty()) return@async emptyList<Meta>()
            val defs = runCatching { client.fetchAllCatalogDefinitions(catalogAddons, forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
                .filter { isAdultPlatform || !it.isAdult }
            val matched = defs.filter { def ->
                val hay = "${def.name} ${def.id} ${def.addonName.orEmpty()}".lowercase()
                tokens.any { tok -> tok.length >= 2 && hay.contains(tok) }
            }.take(6)
            if (matched.isEmpty()) return@async emptyList<Meta>()
            matched.map { def ->
                async {
                    val addon = catalogAddons.firstOrNull { it.id == def.addonId } ?: return@async emptyList()
                    runCatching { client.fetchCatalogItems(addon, def.type, def.id, forceRefresh = forceRefresh) }
                        .getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }

        val addonSearchItems = async {
            if (catalogAddons.isEmpty()) return@async emptyList<Meta>()
            runCatching { client.searchEnabledAddons(catalogAddons, platformName) }.getOrDefault(emptyList())
        }

        val regionalOrAdultExtra = async {
            val isBangla = category.equals("bd", true) || platformId in setOf("chorki", "hoichoi-bd", "hoichoi-in", "bongobd", "bioscope", "toffee", "binge")
            val isIndia = category.equals("india", true)
            val isPakistan = category.equals("pk", true)
            val isAnime = platformId.equals("crunchyroll", true)
            val query = when {
                isAdultPlatform -> platformName
                isBangla -> "bengali"
                isIndia -> "hindi"
                isPakistan -> "urdu"
                isAnime -> "anime"
                else -> platformName
            }
            runCatching { client.searchCinemeta(query) }.getOrDefault(emptyList())
        }

        (matchingAddonItems.await() + addonSearchItems.await() + regionalOrAdultExtra.await())
            .distinctBy { "${it.type}:${it.imdbId ?: it.id.ifBlank { it.displayTitle }}" }
    }

    private suspend fun resolveItemsForCategoryDef(
        def: TmdbClient.PlatformCategoryDef,
        platformName: String,
        category: String?,
        platformId: String?,
        platformPool: List<Meta>,
        forceRefresh: Boolean,
    ): List<Meta> {
        if (AdultPlatformCatalogHelper.isAdultPlatformRequest(platformName, category, platformId)) {
            return AdultPlatformCatalogHelper.resolveAdultCategoryItems(
                def = def,
                platformName = platformName,
                platformId = platformId,
                platformPool = platformPool,
                tmdbClient = TmdbClient(),
            )
        }
        val targetType = if (def.type == "series" || def.type == "tv") "series" else "movie"
        val genreKeyword = genreFilterForDef(def.id)
        val isAdultPlatform = category.equals("adult", true)

        // 1. Filter platform-specific pool items by type and category genre when available
        val poolForType = platformPool.filter { m ->
            val mType = m.type.lowercase()
            val typeOk = if (targetType == "series") (mType == "series" || mType == "tv") else (mType == "movie" || mType.isBlank())
            val genreOk = genreKeyword == null || m.safeGenres.isEmpty() ||
                m.safeGenres.any { g -> genreKeyword.any { kw -> g.contains(kw, ignoreCase = true) } }
            typeOk && genreOk
        }

        // 2. Fetch genre/top catalog directly from enabled Stremio addons or Cinemeta (0 API keys)
        val extra = buildMap<String, String> {
            genreKeyword?.firstOrNull()?.let { put("genre", it) }
        }
        val catalogAddons = selectCatalogCapableAddons(includeAdult = isAdultPlatform, maxCount = 3)
        val addonItems = if (catalogAddons.isNotEmpty()) {
            coroutineScope {
                catalogAddons.map { addon ->
                    async {
                        runCatching {
                            client.fetchCatalogItems(addon, targetType, "top", extra = extra, forceRefresh = forceRefresh)
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten()
            }
        } else emptyList()

        val cinemetaItems = if (addonItems.size < 10) {
            runCatching {
                client.fetchCatalogItems(cinemetaAddon, targetType, "top", extra = extra, forceRefresh = forceRefresh)
            }.getOrDefault(emptyList()).let { list ->
                if (list.isNotEmpty()) list
                else runCatching {
                    client.fetchCatalogItems(cinemetaAddon, targetType, "top", extra = emptyMap(), forceRefresh = forceRefresh)
                }.getOrDefault(emptyList())
            }
        } else emptyList()

        val pageSliceOffset = categoryOffset(def.id, platformName)
        val merged = (poolForType + addonItems + rotateList(cinemetaItems, pageSliceOffset))
            .filter { m ->
                isAdultPlatform || m.safeGenres.none { it.equals("Adult", ignoreCase = true) }
            }
            .distinctBy { it.imdbId ?: it.id.ifBlank { "${it.type}:${it.displayTitle}" } }

        return when (def.id) {
            "top_movies", "top_series" -> merged.sortedByDescending { it.displayRating?.toDoubleOrNull() ?: 0.0 }
            "recent_releases" -> merged.sortedByDescending { it.displayYear.toIntOrNull() ?: 0 }
            else -> merged
        }.take(24)
    }

    private fun genreFilterForDef(defId: String): List<String>? = when (defId) {
        "action_scifi" -> listOf("Action", "Sci-Fi", "Science Fiction", "Adventure")
        "drama_crime" -> listOf("Drama", "Crime", "Mystery")
        "comedy_family" -> listOf("Comedy", "Family")
        "thriller_mystery" -> listOf("Thriller", "Mystery", "Suspense")
        "horror_dark" -> listOf("Horror")
        "animation_anime" -> listOf("Animation", "Anime")
        "romance_indie" -> listOf("Romance", "Drama")
        "documentaries" -> listOf("Documentary")
        else -> null
    }

    private fun categoryOffset(defId: String, platformName: String): Int {
        val seed = (defId.hashCode() * 31 + platformName.lowercase().hashCode()) and 0x7fffffff
        return seed % 12
    }

    private fun <T> rotateList(items: List<T>, offset: Int): List<T> {
        if (items.size <= 1) return items
        val shift = offset % items.size
        return if (shift == 0) items else items.drop(shift) + items.take(shift)
    }
}
