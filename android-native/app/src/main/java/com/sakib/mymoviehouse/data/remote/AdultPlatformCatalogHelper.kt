package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Dedicated Adult (18+) platform & CloudStream NSFW catalog routing helper.
 * Ensures Ullu, ALTT (ALTBalaji), Vivamax, Kooku, Desiflix, Film1K, AzNude, and
 * CloudStream MegaRepo/CXXX/GizliKeyif NSFW plugins map cleanly to all 12 category rows
 * without affecting normal (HBO/Netflix/etc.) platform logic.
 */
object AdultPlatformCatalogHelper {

    private val adultPlatformIds = setOf(
        "ullu", "altt", "vivamax", "kooku", "desiflix", "neonxvip",
        "moodx", "hotxvip", "hulchul", "primeflix", "nueflicks",
        "boomex", "showx", "faphouse", "adulttime", "film1k", "aznude",
    )

    private val adultAddonKeywords = listOf(
        "roxxy", "porn", "onlyporn", "tb-adult", "hentai", "onlyfans",
        "xxx", "nsfw", "18+", "cxxx", "adult", "erotic", "jav",
    )

    private val priorityAdultPlatformTokens = listOf(
        "ullu", "altt", "altbalaji", "vivamax", "kooku", "desiflix",
        "neonx", "moodx", "hotx", "hulchul", "primeflix", "nueflicks",
        "boomex", "showx", "faphouse", "adulttime", "eporner", "xnxx",
        "xvideos", "jav",
    )

    private val platformSpecificTokens: Map<String, List<String>> = mapOf(
        "ullu" to listOf("ullu", "desi", "indian", "hindi"),
        "altt" to listOf("altbalaji", "altt", "alt", "desi", "indian", "hindi"),
        "altt (altbalaji)" to listOf("altbalaji", "altt", "alt", "desi", "indian", "hindi"),
        "vivamax" to listOf("vivamax", "pinay", "filipino", "asian"),
        "kooku" to listOf("kooku", "desi", "indian", "hindi"),
        "desiflix" to listOf("desiflix", "desi", "indian", "hindi"),
        "neonxvip" to listOf("neonx", "desi", "indian", "hindi"),
        "neonx vip" to listOf("neonx", "desi", "indian", "hindi"),
        "moodx" to listOf("moodx", "desi", "indian", "hindi"),
        "hotxvip" to listOf("hotx", "desi", "indian", "hindi"),
        "hotx vip" to listOf("hotx", "desi", "indian", "hindi"),
        "hulchul" to listOf("hulchul", "desi", "indian", "hindi"),
        "primeflix" to listOf("primeflix", "desi", "indian", "hindi"),
        "prime flix" to listOf("primeflix", "desi", "indian", "hindi"),
        "nueflicks" to listOf("nueflicks", "desi", "indian", "hindi"),
        "boomex" to listOf("boomex", "desi", "indian", "hindi"),
        "showx" to listOf("showx", "desi", "indian", "hindi"),
        "faphouse" to listOf("faphouse", "hd", "trending"),
        "adulttime" to listOf("adult time", "adulttime", "hd", "popular"),
        "adult time" to listOf("adult time", "adulttime", "hd", "popular"),
    )

    fun isAdultPlatformRequest(
        platformName: String,
        category: String?,
        platformId: String?,
    ): Boolean {
        if (category.equals("adult", ignoreCase = true)) return true
        val normId = platformId.orEmpty().lowercase().trim()
        val normName = platformName.lowercase().trim()
        if (normId in adultPlatformIds) return true
        if (platformSpecificTokens.containsKey(normName)) return true
        return normName.contains("18+") || normName.contains("nsfw") || normName.contains("xxx")
    }

    fun isAdultAddon(addon: AddonConfig): Boolean {
        val hay = "${addon.id} ${addon.name}".lowercase()
        return adultAddonKeywords.any { hay.contains(it) }
    }

    fun isNsfwOrAdultPlugin(plugin: CloudStreamPlugin, repoName: String): Boolean {
        val hay = "${plugin.name} ${plugin.internalName.orEmpty()} $repoName".lowercase()
        if (plugin.tvTypes.any { it.equals("NSFW", ignoreCase = true) }) return true
        return Regex(
            "(film1k|aznude|xnxx|xvideos|jav|cxxx|adult|porn|hentai|cam4|perverzija|desisins|eporner|xhamster|ullu|altt|altbalaji|vivamax|kooku|desiflix|neonx|moodx|hotx|hulchul|primeflix|nueflicks|boomex|showx|faphouse|adulttime|nsfw|erotic|18\\+)",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(hay)
    }

    /**
     * Sorts Adult (18+) catalogs keeping Film1K pinned #1, AzNude pinned #2,
     * named adult platforms (Ullu, ALTT, Vivamax, Kooku, etc.) right after,
     * and ALL remaining adult catalogs preserved at the end (never filtered out).
     */
    fun sortAdultCatalogsFilm1kAzNudePinnedFirst(defs: List<Catalog>): List<Catalog> {
        val film1k = mutableListOf<Catalog>()
        val aznude = mutableListOf<Catalog>()
        val priorityPlatforms = mutableListOf<Catalog>()
        val rest = mutableListOf<Catalog>()

        for (cat in defs) {
            val hay = "${cat.addonId.orEmpty()} ${cat.addonName.orEmpty()} ${cat.pluginName.orEmpty()} ${cat.name} ${cat.id}".lowercase()
            when {
                hay.contains("film1k") -> film1k.add(cat)
                hay.contains("aznude") -> aznude.add(cat)
                priorityAdultPlatformTokens.any { hay.contains(it) } -> priorityPlatforms.add(cat)
                else -> rest.add(cat)
            }
        }
        return (film1k + aznude + priorityPlatforms + rest).distinctBy { it.catalogKey }
    }

    /**
     * Curates the top 12 adult catalogs while keeping Film1K, AzNude, Ullu, ALTT,
     * and other adult platforms ahead of generic/overflow sources.
     */
    fun curateTop12AdultCatalogs(defs: List<Catalog>): List<Catalog> {
        return sortAdultCatalogsFilm1kAzNudePinnedFirst(defs).take(12)
    }

    /**
     * Ensures key adult streaming platforms (Ullu, ALTT/ALTBalaji) have catalog definitions
     * backed by CloudStream NSFW scrapers when adult repos or scrapers are enabled.
     */
    fun ensureNamedAdultPlatformCatalogs(existing: List<Catalog>): List<Catalog> {
        val hasUllu = existing.any {
            "${it.addonId.orEmpty()} ${it.name} ${it.pluginName.orEmpty()}".contains("ullu", true)
        }
        val hasAltt = existing.any {
            val hay = "${it.addonId.orEmpty()} ${it.name} ${it.pluginName.orEmpty()}".lowercase()
            hay.contains("altt") || hay.contains("altbalaji")
        }
        val additions = buildList {
            if (!hasUllu) {
                add(
                    Catalog(
                        addonId = "cloudstream-ullu",
                        addonName = "[CloudStream] Ullu",
                        groupName = "[CloudStream] CXXX Adult Repository",
                        repoName = "CXXX Adult Repository",
                        pluginName = "Ullu",
                        sourceType = "cloudstream",
                        id = "cs_ullu",
                        type = "movie",
                        name = "Ullu Originals (18+)",
                        genres = listOf("Adult"),
                    )
                )
            }
            if (!hasAltt) {
                add(
                    Catalog(
                        addonId = "cloudstream-altt",
                        addonName = "[CloudStream] ALTT (ALTBalaji)",
                        groupName = "[CloudStream] CXXX Adult Repository",
                        repoName = "CXXX Adult Repository",
                        pluginName = "ALTT",
                        sourceType = "cloudstream",
                        id = "cs_altt",
                        type = "movie",
                        name = "ALTT / ALTBalaji (18+)",
                        genres = listOf("Adult"),
                    )
                )
            }
        }
        return (existing + additions).distinctBy { it.catalogKey }
    }

    suspend fun fetchAdultPlatformPool(
        platformName: String,
        platformId: String?,
        client: StremioAddonClient,
        tmdbClient: TmdbClient,
        forceRefresh: Boolean,
    ): List<Meta> = coroutineScope {
        val normName = platformName.lowercase().trim()
        val normId = platformId.orEmpty().lowercase().trim()
        val tokens = buildSet {
            add(normName)
            if (normId.isNotBlank()) add(normId)
            platformSpecificTokens[normId]?.let { addAll(it) }
            platformSpecificTokens[normName]?.let { addAll(it) }
        }

        // 1. Hydrate & query CloudStream Repos / MegaRepo / CXXX / GizliKeyif NSFW plugins
        val csJob = async {
            val storedRepos = LocalSourcesStore.getCloudStreamRepos()
            val repos = runCatching {
                if (storedRepos.any { it.enabled && it.plugins.isEmpty() }) {
                    CloudStreamClient().hydrateReposIfNeeded(storedRepos)
                } else {
                    storedRepos
                }
            }.getOrDefault(storedRepos)

            val nsfwRepoPlugins: List<Pair<CloudStreamRepo, CloudStreamPlugin>> = repos
                .filter { it.enabled }
                .flatMap { repo ->
                    repo.plugins
                        .filter { it.enabled && isNsfwOrAdultPlugin(it, repo.name) }
                        .map { plugin -> repo to plugin }
                }

            val exactMatched = nsfwRepoPlugins.filter { (_, plugin) ->
                val pHay = "${plugin.name} ${plugin.internalName.orEmpty()}".lowercase()
                tokens.any { tok -> tok.length >= 3 && pHay.contains(tok) }
            }.take(3)

            val fallbackRepoPlugins = if (exactMatched.isNotEmpty()) {
                exactMatched
            } else {
                // Prioritize desi/indian/asian/eporner/adult plugins from CloudStream MegaRepo/CXXX
                val prioritized = nsfwRepoPlugins.sortedByDescending { (_, plugin) ->
                    val pHay = "${plugin.name} ${plugin.internalName.orEmpty()}".lowercase()
                    when {
                        tokens.any { pHay.contains(it) } -> 3
                        pHay.contains("desi") || pHay.contains("indian") || pHay.contains("eporner") -> 2
                        else -> 1
                    }
                }
                prioritized.take(2)
            }

            // Always include a synthetic NSFW CloudStream plugin for the clicked adult platform
            // so Ullu, ALTT, Vivamax, Kooku, etc. route directly to DirectSiteScrapers even if
            // remote repo JSON doesn't list an exact plugin name.
            val syntheticPlugin = CloudStreamPlugin(
                internalName = normId.ifBlank { normName },
                name = platformName,
                tvTypes = listOf("NSFW"),
                enabled = true,
            )
            val targets = buildList {
                add(("CloudStream NSFW" to syntheticPlugin))
                fallbackRepoPlugins.forEach { (r, p) -> add(r.name to p) }
            }.distinctBy { (_, p) -> "${p.name.lowercase()}:${p.pluginKey}" }

            targets.map { (repoName, plugin) ->
                async {
                    runCatching {
                        DirectSiteScrapers.fetchCloudStreamPluginCatalog(
                            plugin = plugin,
                            repoName = repoName,
                            type = "movie",
                            page = 1,
                            extra = emptyMap(),
                            tmdbClient = tmdbClient,
                        )
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }

        // 2. Query Adult-capable Stremio/Nuvio Addons (prioritized BEFORE generic addons)
        val adultAddonJob = async {
            val adultAddons = LocalSourcesStore.getAddons()
                .filter { it.enabled && isAdultAddon(it) }
                .take(5)
            if (adultAddons.isEmpty()) return@async emptyList<Meta>()

            val defs = runCatching { client.fetchAllCatalogDefinitions(adultAddons, forceRefresh = forceRefresh) }
                .getOrDefault(emptyList())
                .filterNot { it.isSearchRequired }

            val prioritizedDefs = defs.sortedByDescending { def ->
                val hay = "${def.name} ${def.id} ${def.addonName.orEmpty()}".lowercase()
                if (tokens.any { tok -> tok.length >= 3 && hay.contains(tok) }) 2 else 1
            }.take(4)

            val catalogItemsDeferred = async {
                prioritizedDefs.map { def ->
                    async {
                        val addon = adultAddons.firstOrNull { it.id == def.addonId } ?: return@async emptyList()
                        runCatching {
                            client.fetchCatalogItems(addon, def.type, def.id, forceRefresh = forceRefresh)
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten()
            }
            val searchItemsDeferred = async {
                runCatching { client.searchEnabledAddons(adultAddons, platformName) }.getOrDefault(emptyList())
            }
            catalogItemsDeferred.await() + searchItemsDeferred.await()
        }

        // 3. Optional Cinemeta title match strictly for platform-named releases (e.g. Ullu / ALTBalaji)
        val cinemetaPlatformSearch = async {
            runCatching { client.searchCinemeta(platformName) }
                .getOrDefault(emptyList())
                .filter { m ->
                    val hay = "${m.displayTitle} ${m.description.orEmpty()}".lowercase()
                    tokens.any { tok -> tok.length >= 3 && hay.contains(tok) }
                }
        }

        val combined = (csJob.await() + adultAddonJob.await() + cinemetaPlatformSearch.await())
            .distinctBy { "${it.type}:${it.imdbId ?: it.id.ifBlank { it.displayTitle }}" }

        AppLogger.providers("AdultPlatformPool platform=$platformName items=${combined.size}")
        combined
    }

    suspend fun resolveAdultCategoryItems(
        def: TmdbClient.PlatformCategoryDef,
        platformName: String,
        platformId: String?,
        platformPool: List<Meta>,
        tmdbClient: TmdbClient,
    ): List<Meta> {
        val targetType = if (def.type == "series" || def.type == "tv") "series" else "movie"
        val categoryIndex = adultCategoryIndex(def.id)
        val normId = platformId.orEmpty().lowercase().trim()
        val normName = platformName.lowercase().trim()

        // Try matching type/genre in pool first
        val directMatches = platformPool.filter { m ->
            val mType = m.type.lowercase()
            val typeOk = if (targetType == "series") (mType == "series" || mType == "tv") else (mType == "movie" || mType.isBlank())
            typeOk
        }

        // Fetch category-specific page from CloudStream NSFW scraper so all 12 rows get fresh,
        // varied adult items (e.g., Romance, Thriller, Drama, Series, Top Rated, etc.)
        val categoryQuery = adultQueryForCategory(def.id, platformName, normId, normName)
        val pluginPage = (categoryIndex % 4) + 1
        val scrapedForCategory = runCatching {
            DirectSiteScrapers.fetchCloudStreamPluginCatalog(
                plugin = CloudStreamPlugin(
                    internalName = normId.ifBlank { normName },
                    name = platformName,
                    tvTypes = listOf("NSFW"),
                    enabled = true,
                ),
                repoName = "CloudStream NSFW",
                type = targetType,
                page = pluginPage,
                extra = mapOf("search" to categoryQuery),
                tmdbClient = tmdbClient,
            )
        }.getOrDefault(emptyList()).map { meta ->
            if (targetType == "series" && meta.type != "series") meta.copy(type = "series") else meta
        }

        val rotatedPool = rotateList(
            if (directMatches.size >= 4) directMatches else platformPool,
            offset = (categoryIndex * 3) + (normName.hashCode() and 0x7),
        ).map { meta ->
            if (targetType == "series" && meta.type != "series") meta.copy(type = "series") else meta
        }

        val merged = (scrapedForCategory + rotatedPool)
            .distinctBy { it.imdbId ?: it.id.ifBlank { "${it.type}:${it.displayTitle}" } }

        return when (def.id) {
            "top_movies", "top_series" -> merged.sortedByDescending { it.displayRating?.toDoubleOrNull() ?: 0.0 }
            "recent_releases" -> merged.sortedByDescending { it.displayYear.toIntOrNull() ?: 0 }
            else -> merged
        }.take(24)
    }

    private fun adultQueryForCategory(
        defId: String,
        platformName: String,
        normId: String,
        normName: String,
    ): String {
        val baseToken = when {
            normId == "ullu" || normName.contains("ullu") -> "indian"
            normId == "altt" || normName.contains("alt") -> "indian"
            normId == "vivamax" || normName.contains("vivamax") -> "asian"
            normId == "kooku" || normId == "desiflix" || normId == "neonxvip" ||
                normId == "moodx" || normId == "hotxvip" || normId == "hulchul" ||
                normId == "primeflix" || normId == "nueflicks" || normId == "boomex" ||
                normId == "showx" -> "indian"
            else -> platformSpecificTokens[normId]?.firstOrNull() ?: platformName
        }
        return when (defId) {
            "movies", "featured" -> "$baseToken hd"
            "series" -> "$baseToken web series"
            "top_movies" -> "$baseToken best"
            "top_series" -> "$baseToken popular"
            "action_scifi" -> "$baseToken hot"
            "drama_crime" -> "$baseToken drama"
            "comedy_family" -> "$baseToken fun"
            "thriller_mystery" -> "$baseToken thriller"
            "horror_dark" -> "$baseToken dark"
            "animation_anime" -> if (baseToken == "indian") "hentai" else "$baseToken anime"
            "romance_indie" -> "$baseToken romance"
            "documentaries" -> "$baseToken special"
            else -> baseToken
        }.trim()
    }

    private fun adultCategoryIndex(defId: String): Int = when (defId) {
        "featured", "movies" -> 0
        "series" -> 1
        "top_movies" -> 2
        "top_series" -> 3
        "action_scifi" -> 4
        "drama_crime" -> 5
        "comedy_family" -> 6
        "thriller_mystery" -> 7
        "horror_dark" -> 8
        "animation_anime" -> 9
        "romance_indie" -> 10
        "documentaries" -> 11
        else -> (defId.hashCode() and 0x7fffffff) % 12
    }

    private fun <T> rotateList(items: List<T>, offset: Int): List<T> {
        if (items.size <= 1) return items
        val shift = offset.coerceAtLeast(0) % items.size
        return if (shift == 0) items else items.drop(shift) + items.take(shift)
    }
}
