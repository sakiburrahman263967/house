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
        "sony" to listOf("sonyliv", "sony"),
        "hotstar" to listOf("hotstar", "jiohotstar", "jio"),
        "zee5" to listOf("zee5", "zee"),
        "hoichoi" to listOf("hoichoi", "bengali", "bangla"),
        "chorki" to listOf("chorki", "bengali", "bangla"),
        "bongo" to listOf("bongo", "bengali", "bangla"),
        "ullu" to listOf("ullu", "hindi"),
        "altbalaji" to listOf("altbalaji", "alt", "hindi"),
        "kukufm" to listOf("kuku", "hindi"),
        "mubi" to listOf("mubi", "indie"),
        "crunchyroll" to listOf("crunchyroll", "anime"),
    )

    suspend fun fetchTrendingCatalogsForHero(forceRefresh: Boolean = false): List<Catalog> = coroutineScope {
        val enabledAddons = LocalSourcesStore.getAddons().filter { it.enabled }
        val addonRows = if (enabledAddons.isNotEmpty()) {
            runCatching { client.fetchAddonHomeCatalogs(enabledAddons, forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
                .filter { it.safeItems.isNotEmpty() }
        } else emptyList()

        if (addonRows.any { row -> row.safeItems.any { !it.bestBackdrop.isNullOrBlank() } }) {
            return@coroutineScope addonRows
        }

        val cinemetaMovies = async {
            runCatching { client.fetchCatalogItems(cinemetaAddon, "movie", "top", forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
        }
        val cinemetaSeries = async {
            runCatching { client.fetchCatalogItems(cinemetaAddon, "series", "top", forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
        }

        val rows = buildList {
            val m = cinemetaMovies.await().take(20)
            if (m.isNotEmpty()) {
                add(
                    Catalog(
                        addonId = "cinemeta",
                        addonName = "Cinemeta",
                        groupName = "Trending Movies",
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
                        groupName = "Trending Series",
                        sourceType = "stremio",
                        id = "top",
                        type = "series",
                        name = "Trending Series",
                        items = s,
                    )
                )
            }
        }
        (addonRows + rows).distinctBy { it.catalogKey }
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
                val items = resolveItemsForCategoryDef(def, platformName, category, pool, forceRefresh)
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
        val enabledAddons = LocalSourcesStore.getAddons().filter { it.enabled }
        val tokens = buildSet {
            add(platformName.lowercase().trim())
            platformId?.lowercase()?.trim()?.takeIf { it.isNotBlank() }?.let { add(it) }
            platformAliases[platformId.orEmpty().lowercase()]?.let { addAll(it) }
            platformAliases[platformName.lowercase().trim()]?.let { addAll(it) }
        }

        val matchingAddonItems = async {
            if (enabledAddons.isEmpty()) return@async emptyList<Meta>()
            val defs = runCatching { client.fetchAllCatalogDefinitions(enabledAddons, forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
            val matched = defs.filter { def ->
                val hay = "${def.name} ${def.id} ${def.addonName.orEmpty()}".lowercase()
                tokens.any { tok -> tok.length >= 2 && hay.contains(tok) }
            }.take(6)
            if (matched.isEmpty()) return@async emptyList<Meta>()
            matched.map { def ->
                async {
                    val addon = enabledAddons.firstOrNull { it.id == def.addonId } ?: return@async emptyList()
                    runCatching { client.fetchCatalogItems(addon, def.type, def.id, forceRefresh = forceRefresh) }
                        .getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }

        val addonSearchItems = async {
            if (enabledAddons.isEmpty()) return@async emptyList<Meta>()
            runCatching { client.searchEnabledAddons(enabledAddons, platformName) }.getOrDefault(emptyList())
        }

        val regionalOrAdultExtra = async {
            val isBangla = category.equals("bd", true) || platformId in setOf("chorki", "hoichoi", "bongo")
            val isAdult = category.equals("adult", true)
            val isAnime = platformId.equals("crunchyroll", true)
            val query = when {
                isAdult -> "adult"
                isBangla -> "bengali"
                isAnime -> "anime"
                else -> platformName
            }
            val direct = if (enabledAddons.isNotEmpty()) emptyList() else runCatching {
                client.searchCinemeta(query)
            }.getOrDefault(emptyList())
            direct
        }

        (matchingAddonItems.await() + addonSearchItems.await() + regionalOrAdultExtra.await())
            .distinctBy { "${it.type}:${it.imdbId ?: it.id.ifBlank { it.displayTitle }}" }
    }

    private suspend fun resolveItemsForCategoryDef(
        def: TmdbClient.PlatformCategoryDef,
        platformName: String,
        category: String?,
        platformPool: List<Meta>,
        forceRefresh: Boolean,
    ): List<Meta> {
        val targetType = if (def.type == "series" || def.type == "tv") "series" else "movie"
        val genreKeyword = genreFilterForDef(def.id)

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
        val catalogId = when (def.id) {
            "top_movies", "top_series", "featured" -> "top"
            else -> "top"
        }

        val enabledAddons = LocalSourcesStore.getAddons().filter { it.enabled }
        val addonItems = if (enabledAddons.isNotEmpty()) {
            coroutineScope {
                enabledAddons.take(3).map { addon ->
                    async {
                        runCatching {
                            client.fetchCatalogItems(addon, targetType, catalogId, extra = extra, forceRefresh = forceRefresh)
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
                val isAdultPlatform = category.equals("adult", true)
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
