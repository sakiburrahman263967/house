package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.CacheKind
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.AddonHealthItem
import com.sakib.mymoviehouse.data.model.AddonManifest
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CatalogResponse
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.MetaResponse
import com.sakib.mymoviehouse.data.model.PlayableStream
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.StreamSourceType
import com.sakib.mymoviehouse.data.model.StreamsResponse
import com.sakib.mymoviehouse.data.model.Video
import com.sakib.mymoviehouse.data.model.mergeCastLists
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.MediaImageUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Direct on-device Stremio & Nuvio Addon client using OkHttp + Gson + Room http_cache.
 * Fetches manifest.json, browseable catalogs, search catalogs, Cinemeta metadata,
 * addon latency health, and playable streams directly from addon endpoints.
 */
class StremioAddonClient {

    private data class CachedManifest(val manifest: AddonManifest, val timestamp: Long)

    private val manifestCache = ConcurrentHashMap<String, CachedManifest>()
    private val invalidatedManifestUrls = ConcurrentHashMap.newKeySet<String>()
    private val manifestEpoch = AtomicLong(0L)
    private val invalidationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val qualityRegex = Regex("(4K|2160p|1440p|1080p|720p|480p|360p|UHD|FHD|HD|SD)", RegexOption.IGNORE_CASE)
    private val sizeRegex = Regex("(\\d+(?:\\.\\d+)?\\s*(?:GB|MB|GiB|MiB))", RegexOption.IGNORE_CASE)
    private val audioRegex = Regex("(Atmos|DDP5\\.1|EAC3|AC3|DTS-HD|DTS|TrueHD|AAC|5\\.1|7\\.1|Dual Audio|Multi Audio)", RegexOption.IGNORE_CASE)
    private val vlcPreferredRegex = Regex(
        "(\\.mkv(\\b|\\?)|\\.avi(\\b|\\?)|\\.ts(\\b|\\?)|\\bac3\\b|\\be-?ac3\\b|\\bddp\\b|\\bdd\\+|\\bdts(-hd)?\\b|\\btruehd\\b|\\bhevc\\b|\\bh\\.?265\\b|\\bx265\\b)",
        RegexOption.IGNORE_CASE
    )

    private fun baseUrlOf(manifestUrl: String): String =
        manifestUrl.trim().trimEnd('/').replace(Regex("/manifest\\.json$", RegexOption.IGNORE_CASE), "")

    suspend fun invalidateManifestCacheAsync(manifestUrl: String? = null) {
        invalidateManifestCache(manifestUrl)
        HttpCacheRepository.invalidateKind(CacheKind.CATALOG)
    }

    fun invalidateManifestCache(manifestUrl: String? = null) {
        if (manifestUrl.isNullOrBlank()) {
            val size = manifestCache.size
            manifestCache.clear()
            invalidatedManifestUrls.clear()
            manifestEpoch.incrementAndGet()
            PersistentApiCache.invalidateNamespace(NS_MANIFEST)
            PersistentApiCache.invalidateNamespace(NS_CATALOG_ITEMS)
            invalidationScope.launch {
                runCatching { HttpCacheRepository.invalidateKind(CacheKind.CATALOG) }
            }
            AppLogger.addon("manifestCache cleared (entries=$size)")
        } else {
            val clean = manifestUrl.trim()
            manifestCache.remove(clean)
            val base = baseUrlOf(clean)
            manifestCache.remove(base)
            manifestCache.remove("$base/manifest.json")
            invalidatedManifestUrls.add(clean)
            invalidatedManifestUrls.add("$base/manifest.json")
            PersistentApiCache.invalidate(NS_MANIFEST, clean)
            if (base != clean) {
                PersistentApiCache.invalidate(NS_MANIFEST, "$base/manifest.json")
            }
            val epochNow = manifestEpoch.get()
            invalidationScope.launch {
                runCatching {
                    HttpCacheRepository.invalidateKey("manifest|$clean|v$epochNow", CacheKind.CATALOG)
                    if (base != clean) {
                        HttpCacheRepository.invalidateKey("manifest|$base/manifest.json|v$epochNow", CacheKind.CATALOG)
                    }
                }
            }
            AppLogger.addon("manifestCache invalidated host=${AppLogger.maskUrl(clean)}")
        }
    }

    suspend fun fetchManifest(addon: AddonConfig, forceRefresh: Boolean = false): AddonManifest? {
        val now = System.currentTimeMillis()
        val wasInvalidated = invalidatedManifestUrls.remove(addon.manifestUrl)
        val effectiveForce = forceRefresh || wasInvalidated
        if (!effectiveForce) {
            manifestCache[addon.manifestUrl]?.let {
                if (now - it.timestamp < MANIFEST_TTL_MS) return it.manifest
            }
        }
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = MANIFEST_TTL_MS,
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val res = HttpCacheRepository.cachedFetch(
            key = "manifest|${addon.manifestUrl}|v${manifestEpoch.get()}",
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = addon.id,
            forceRefresh = effectiveForce,
            timeoutMs = 8_000L,
            parser = { body -> runCatching { HttpClients.gson.fromJson(body, AddonManifest::class.java) }.getOrNull() },
            onRefreshed = { freshManifest ->
                manifestCache[addon.manifestUrl] = CachedManifest(freshManifest, System.currentTimeMillis())
            },
            fetcher = { existingEtag ->
                val http = HttpClients.getStringWithMeta(addon.manifestUrl, ifNoneMatch = existingEtag)
                when {
                    http.notModified -> HttpCacheEngine.RawFetchPayload(body = "", notModified = true, etag = http.etag)
                    http.isSuccess && !http.body.isNullOrBlank() -> {
                        val parsed = runCatching { HttpClients.gson.fromJson(http.body, AddonManifest::class.java) }.getOrNull()
                        if (parsed != null) {
                            HttpCacheEngine.RawFetchPayload(
                                body = http.body,
                                etag = http.etag,
                                isEmptyPayload = false,
                                freshTtlOverrideMs = parsed.cacheMaxAge?.takeIf { it > 0L }?.let { it * 1000L },
                            )
                        } else null
                    }
                    else -> null
                }
            },
        )
        val manifest = res?.value ?: return null
        manifestCache[addon.manifestUrl] = CachedManifest(manifest, now)
        return manifest
    }

    suspend fun checkAddonsHealth(
        addons: List<AddonConfig>,
        forceRefresh: Boolean = false,
    ): List<AddonHealthItem> = supervisorScope {
        addons.map { addon ->
            async {
                val healthKey = "${addon.id}|${addon.manifestUrl}|${addon.enabled}"
                if (!forceRefresh) {
                    PersistentApiCache.get(
                        namespace = NS_HEALTH,
                        key = healthKey,
                        clazz = AddonHealthItem::class.java,
                    )?.let { return@async it.value }
                }
                val (ok, latency, err) = HttpClients.timedGetString(addon.manifestUrl)
                val item = AddonHealthItem(
                    id = addon.id,
                    name = addon.name,
                    status = if (ok) "ok" else "error",
                    latency = latency,
                    error = if (ok) null else (err ?: "Unreachable"),
                    enabled = addon.enabled,
                )
                if (ok) {
                    PersistentApiCache.put(NS_HEALTH, healthKey, item, HEALTH_TTL_MS)
                }
                item
            }
        }.map { deferred -> runCatching { deferred.await() }.getOrNull() }.filterNotNull()
    }

    private fun isSubtitleOnlyAddon(addon: AddonConfig): Boolean =
        addon.id.lowercase() in SUBTITLE_ONLY_ADDON_IDS

    private fun isYouTubioAddon(addon: AddonConfig): Boolean =
        addon.id.equals("youtubio", ignoreCase = true) ||
            addon.manifestUrl.contains("youtubio", ignoreCase = true) ||
            addon.name.contains("youtubio", ignoreCase = true)

    private fun isLikelyAdultAddon(addon: AddonConfig): Boolean {
        val hay = "${addon.id} ${addon.name}".lowercase()
        return ADULT_ADDON_KEYWORDS.any { hay.contains(it) }
    }

    private fun normalizeCatalogTitle(addonId: String, cat: Catalog): String {
        val rawName = cat.name.trim()
        if (addonId.equals("cinemeta", ignoreCase = true) &&
            cat.id.equals("year", ignoreCase = true) &&
            (rawName.equals("New", ignoreCase = true) || rawName.isBlank())
        ) {
            return if (cat.type.equals("series", ignoreCase = true) || cat.type.equals("tv", ignoreCase = true)) {
                "Latest Series"
            } else {
                "Latest Movies"
            }
        }
        return rawName.takeIf { it.isNotBlank() }
            ?: "${cat.id.replaceFirstChar { c -> c.uppercase() }} (${cat.type})"
    }

    suspend fun fetchAllCatalogDefinitions(
        addons: List<AddonConfig>,
        forceRefresh: Boolean = false,
    ): List<Catalog> = coroutineScope {
        addons.filter { it.enabled && !isSubtitleOnlyAddon(it) && !isYouTubioAddon(it) }.map { addon ->
            async {
                val manifest = withTimeoutOrNull(4_500L) {
                    runCatching { fetchManifest(addon, forceRefresh = forceRefresh) }.getOrNull()
                } ?: return@async emptyList()
                val label = manifest.name?.takeIf { it.isNotBlank() } ?: addon.name
                val base = baseUrlOf(addon.manifestUrl)
                manifest.safeCatalogs
                    .distinctBy { "${it.type}:${it.id}" }
                    .map { cat ->
                        val catTitle = normalizeCatalogTitle(addon.id, cat)
                        cat.copy(
                            addonId = addon.id,
                            addonName = label,
                            groupName = label,
                            sourceType = "stremio",
                            baseUrl = base,
                            name = catTitle,
                            items = cat.safeItems,
                            genres = cat.safeGenres,
                            extraRequired = cat.safeExtraRequired,
                            cacheMaxAge = cat.cacheMaxAge ?: manifest.cacheMaxAge,
                        )
                    }
            }
        }.awaitAll().flatten()
    }

    /**
     * Fetches Home catalog rows from enabled non-adult Stremio/Nuvio addons with strict per-addon timeouts
     * so offline/slow hosts never delay the initial Home screen render.
     */
    suspend fun fetchAddonHomeCatalogs(
        addons: List<AddonConfig>,
        forceRefresh: Boolean = false,
    ): List<Catalog> = coroutineScope {
        val enabled = addons.filter {
            it.enabled && !isSubtitleOnlyAddon(it) && !isYouTubioAddon(it) && !isLikelyAdultAddon(it)
        }
        if (enabled.isEmpty()) {
            AppLogger.addon("fetchAddonHomeCatalogs skipped (0 eligible enabled addons)")
            return@coroutineScope emptyList()
        }

        val ordered = enabled.sortedByDescending {
            it.id.equals("cinemeta", ignoreCase = true) || it.manifestUrl.contains("cinemeta", ignoreCase = true)
        }

        val rows = ordered.map { addon ->
            async {
                val isCinemeta = addon.id.equals("cinemeta", ignoreCase = true) ||
                    addon.manifestUrl.contains("cinemeta", ignoreCase = true)
                val perAddonTimeout = if (isCinemeta) 6_500L else 4_500L
                val maxCatalogs = if (isCinemeta) 6 else 3

                withTimeoutOrNull(perAddonTimeout) {
                    val manifest = runCatching {
                        fetchManifest(addon, forceRefresh = forceRefresh)
                    }.getOrNull() ?: return@withTimeoutOrNull emptyList()
                    val label = manifest.name?.takeIf { it.isNotBlank() } ?: addon.name
                    val base = baseUrlOf(addon.manifestUrl)
                    val browseableDefs = manifest.safeCatalogs
                        .filter { !it.hasRequiredExtra && !it.isAdult }
                        .distinctBy { "${it.type}:${it.id}" }
                        .take(maxCatalogs)

                    browseableDefs.map { cat ->
                        async {
                            val effectiveMaxAge = cat.cacheMaxAge ?: manifest.cacheMaxAge
                            val items = runCatching {
                                fetchCatalogItems(
                                    addon = addon,
                                    type = cat.type,
                                    catalogId = cat.id,
                                    forceRefresh = forceRefresh,
                                    cacheMaxAgeSec = effectiveMaxAge,
                                )
                            }.getOrDefault(emptyList()).take(25).map { meta ->
                                meta.copy(
                                    type = meta.type.ifBlank { cat.type },
                                    addonId = meta.addonId ?: addon.id,
                                    addonName = meta.addonName ?: label,
                                )
                            }
                            if (items.isEmpty()) return@async null
                            val catTitle = normalizeCatalogTitle(addon.id, cat)
                            cat.copy(
                                addonId = addon.id,
                                addonName = label,
                                groupName = label,
                                sourceType = "stremio",
                                baseUrl = base,
                                name = catTitle,
                                items = items,
                                genres = cat.safeGenres,
                                extraRequired = cat.safeExtraRequired,
                                cacheMaxAge = effectiveMaxAge,
                            )
                        }
                    }.awaitAll().filterNotNull()
                }.orEmpty()
            }
        }.awaitAll().flatten()
        AppLogger.addon("fetchAddonHomeCatalogs -> eligibleAddons=${ordered.size}, rows=${rows.size}")
        rows
    }

    suspend fun fetchCatalogItems(
        addon: AddonConfig,
        type: String,
        catalogId: String,
        extra: Map<String, String> = emptyMap(),
        forceRefresh: Boolean = false,
        cacheMaxAgeSec: Long? = null,
        onRefreshed: (suspend (List<Meta>) -> Unit)? = null,
    ): List<Meta> {
        val base = baseUrlOf(addon.manifestUrl)
        val extraSuffix = if (extra.isEmpty()) {
            ""
        } else {
            val parts = extra.entries.sortedBy { it.key }.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
            }
            "/$parts"
        }
        val cleanType = URLEncoder.encode(type.ifBlank { "movie" }, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val cleanCatalogId = URLEncoder.encode(catalogId, StandardCharsets.UTF_8.name()).replace("+", "%20")
        val url = "$base/catalog/$cleanType/$cleanCatalogId$extraSuffix.json"

        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getCatalogFreshTtlMs(cacheMaxAgeSec),
            staleMs = PrefsStore.getCatalogStaleTtlMs(),
        )
        val result = HttpCacheRepository.cachedFetch(
            key = "catalog|${addon.id}|$url",
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = addon.id,
            forceRefresh = forceRefresh,
            timeoutMs = 10_000L,
            parser = { body ->
                runCatching {
                    parseCatalogMetasFromJson(
                        body = body,
                        baseUrl = base,
                        fallbackType = type,
                        addonId = addon.id,
                        addonName = addon.name,
                    ).takeIf { it.isNotEmpty() }
                }.getOrNull()
            },
            onRefreshed = onRefreshed,
            fetcher = { existingEtag ->
                val http = HttpClients.getStringWithMeta(url, ifNoneMatch = existingEtag)
                when {
                    http.notModified -> HttpCacheEngine.RawFetchPayload(body = "", notModified = true, etag = http.etag)
                    http.isSuccess && !http.body.isNullOrBlank() -> {
                        val metas = parseCatalogMetasFromJson(
                            body = http.body,
                            baseUrl = base,
                            fallbackType = type,
                            addonId = addon.id,
                            addonName = addon.name,
                        )
                        val respObj = runCatching { HttpClients.gson.fromJson(http.body, CatalogResponse::class.java) }.getOrNull()
                        val responseMaxAge = respObj?.cacheMaxAge ?: http.cacheMaxAgeSec ?: cacheMaxAgeSec
                        HttpCacheEngine.RawFetchPayload(
                            body = http.body,
                            etag = http.etag,
                            isEmptyPayload = metas.isEmpty(),
                            freshTtlOverrideMs = responseMaxAge?.takeIf { it > 0L }?.let { it * 1000L },
                        )
                    }
                    else -> null
                }
            },
        )
        return result?.value.orEmpty()
    }

    suspend fun searchEnabledAddons(addons: List<AddonConfig>, query: String): List<Meta> = coroutineScope {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@coroutineScope emptyList()
        val enabled = addons.filter { addon ->
            addon.enabled &&
                !addon.id.equals("youtubio", ignoreCase = true) &&
                !addon.manifestUrl.contains("youtubio", ignoreCase = true) &&
                !addon.name.equals("youtubio", ignoreCase = true)
        }
        if (enabled.isEmpty()) return@coroutineScope emptyList()
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())

        enabled.map { addon ->
            async {
                withTimeoutOrNull(5_000L) {
                    val manifest = fetchManifest(addon) ?: return@withTimeoutOrNull emptyList()
                    val label = manifest.name?.takeIf { it.isNotBlank() } ?: addon.name
                    val base = baseUrlOf(addon.manifestUrl)
                    val searchCatalogs = manifest.safeCatalogs
                        .filter { it.supportsSearch }
                        .ifEmpty {
                            manifest.safeTypes.distinct().map { t ->
                                Catalog(id = "top", type = t, name = "Search $t")
                            }
                        }
                        .distinctBy { "${it.type}:${it.id}" }
                        .take(6)

                    searchCatalogs.map { cat ->
                        async {
                            try {
                                val cleanType = URLEncoder.encode(cat.type.ifBlank { "movie" }, StandardCharsets.UTF_8.name()).replace("+", "%20")
                                val cleanCatId = URLEncoder.encode(cat.id, StandardCharsets.UTF_8.name()).replace("+", "%20")
                                val body = HttpClients.getString(
                                    "$base/catalog/$cleanType/$cleanCatId/search=$encoded.json"
                                ) ?: return@async emptyList()
                                parseCatalogMetasFromJson(
                                    body = body,
                                    baseUrl = base,
                                    fallbackType = cat.type,
                                    addonId = addon.id,
                                    addonName = label,
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }
                    }.awaitAll().flatten()
                }.orEmpty()
            }
        }.awaitAll().flatten().take(40)
    }

    suspend fun fetchCinemetaCatalogs(): List<Catalog> = coroutineScope {
        val base = "https://v3-cinemeta.strem.io"
        val targets = listOf(
            Triple("movie", "top", "Popular"),
            Triple("series", "top", "Popular"),
        )
        targets.map { (type, catId, title) ->
            async {
                try {
                    val tmpAddon = AddonConfig("cinemeta", "Cinemeta", "$base/manifest.json", enabled = true, builtin = true)
                    val metas = fetchCatalogItems(tmpAddon, type, catId).take(20)
                    if (metas.isEmpty()) null
                    else Catalog(
                        addonId = "cinemeta",
                        addonName = "Cinemeta",
                        groupName = "Cinemeta",
                        sourceType = "stremio",
                        id = catId,
                        type = type,
                        name = title,
                        items = metas,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    null
                }
            }
        }.awaitAll().filterNotNull()
    }

    suspend fun searchCinemeta(query: String): List<Meta> = coroutineScope {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        listOf("movie", "series").map { type ->
            async {
                withTimeoutOrNull(4_000L) {
                    try {
                        val body = HttpClients.getString(
                            "https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json"
                        ) ?: return@withTimeoutOrNull emptyList()
                        parseCatalogMetasFromJson(
                            body = body,
                            baseUrl = "https://v3-cinemeta.strem.io",
                            fallbackType = type,
                            addonId = "cinemeta",
                            addonName = "Cinemeta",
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        emptyList()
                    }
                }.orEmpty()
            }
        }.awaitAll().flatten().take(24)
    }

    suspend fun fetchCinemetaMeta(
        type: String,
        id: String,
        forceRefresh: Boolean = false,
    ): Meta? {
        val baseId = id.substringBefore(":")
        if (!baseId.startsWith("tt", ignoreCase = true)) return null
        val encodedId = URLEncoder.encode(baseId, StandardCharsets.UTF_8.name())
        val base = "https://v3-cinemeta.strem.io"
        val url = "$base/meta/$type/$encodedId.json"
        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val isSeries = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
        return HttpCacheRepository.cachedFetch(
            key = "meta|cinemeta|$type|$baseId",
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "cinemeta",
            forceRefresh = forceRefresh,
            timeoutMs = META_PER_ADDON_TIMEOUT_MS,
            parser = { body ->
                runCatching { parseMetaFromJson(body, baseUrl = base) }.getOrNull()
            },
            fetcher = { existingEtag ->
                val http = HttpClients.getStringWithMeta(url, ifNoneMatch = existingEtag)
                when {
                    http.notModified -> HttpCacheEngine.RawFetchPayload(body = "", notModified = true, etag = http.etag)
                    http.isSuccess && !http.body.isNullOrBlank() -> {
                        val parsed = runCatching { parseMetaFromJson(http.body, baseUrl = base) }.getOrNull()
                        if (parsed != null) {
                            HttpCacheEngine.RawFetchPayload(
                                body = http.body,
                                etag = http.etag,
                                isEmptyPayload = isSeries && parsed.safeVideos.isEmpty(),
                            )
                        } else null
                    }
                    else -> null
                }
            },
        )?.value
    }

    suspend fun fetchMetaFromAddon(
        addon: AddonConfig,
        type: String,
        id: String,
        forceRefresh: Boolean = false,
    ): Meta? {
        val manifest = fetchManifest(addon)
        if (manifest != null && !manifest.supportsResource("meta")) return null
        val prefixes = manifest?.idPrefixesForResource("meta").orEmpty()
        val baseId = when {
            id.startsWith("tt", ignoreCase = true) -> id.substringBefore(":")
            id.count { it == ':' } >= 2 -> id.split(":").take(2).joinToString(":")
            else -> id
        }
        if (prefixes.isNotEmpty() && prefixes.none { id.startsWith(it, ignoreCase = true) || baseId.startsWith(it, ignoreCase = true) }) {
            return null
        }
        val metaTypes = manifest?.typesForResource("meta").orEmpty()
        val reqType = when {
            metaTypes.isEmpty() -> type.ifBlank { "movie" }
            metaTypes.any { it.equals(type, ignoreCase = true) } -> type
            type.equals("series", ignoreCase = true) && metaTypes.any { it.equals("tv", ignoreCase = true) } -> "tv"
            type.equals("tv", ignoreCase = true) && metaTypes.any { it.equals("series", ignoreCase = true) } -> "series"
            else -> return null
        }
        val base = baseUrlOf(addon.manifestUrl)
        val encodedType = URLEncoder.encode(reqType, StandardCharsets.UTF_8.name())
        val encodedId = URLEncoder.encode(baseId, StandardCharsets.UTF_8.name())
        val url = "$base/meta/$encodedType/$encodedId.json"

        val ttl = HttpCacheEngine.FetchTtl(
            freshMs = PrefsStore.getMetaFreshTtlMs(),
            staleMs = PrefsStore.getMetaStaleTtlMs(),
        )
        val isSeries = reqType.equals("series", ignoreCase = true) || reqType.equals("tv", ignoreCase = true)
        return HttpCacheRepository.cachedFetch(
            key = "meta|${addon.id}|$reqType|$baseId",
            kind = CacheKind.META,
            ttl = ttl,
            addonId = addon.id,
            forceRefresh = forceRefresh,
            timeoutMs = META_PER_ADDON_TIMEOUT_MS,
            parser = { body ->
                runCatching { parseMetaFromJson(body, baseUrl = base) }.getOrNull()
            },
            fetcher = { existingEtag ->
                val http = HttpClients.getStringWithMeta(url, ifNoneMatch = existingEtag)
                when {
                    http.notModified -> HttpCacheEngine.RawFetchPayload(body = "", notModified = true, etag = http.etag)
                    http.isSuccess && !http.body.isNullOrBlank() -> {
                        val parsed = runCatching { parseMetaFromJson(http.body, baseUrl = base) }.getOrNull()
                        if (parsed != null) {
                            HttpCacheEngine.RawFetchPayload(
                                body = http.body,
                                etag = http.etag,
                                isEmptyPayload = isSeries && parsed.safeVideos.isEmpty(),
                            )
                        } else null
                    }
                    else -> null
                }
            },
        )?.value
    }

    internal fun parseCatalogMetasFromJson(
        body: String,
        baseUrl: String? = null,
        fallbackType: String? = null,
        addonId: String? = null,
        addonName: String? = null,
    ): List<Meta> {
        val rootEl = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return emptyList()
        val arrayEl = when {
            rootEl.isJsonObject -> {
                val obj = rootEl.asJsonObject
                obj.getAsJsonArray("metas")
                    ?: obj.getAsJsonArray("items")
                    ?: obj.getAsJsonArray("results")
                    ?: obj.getAsJsonArray("data")
            }
            rootEl.isJsonArray -> rootEl.asJsonArray
            else -> null
        } ?: return emptyList()

        return arrayEl.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            parseMetaObject(
                obj = el.asJsonObject,
                baseUrl = baseUrl,
                fallbackType = fallbackType,
                addonId = addonId,
                addonName = addonName,
            )
        }
    }

    internal fun parseMetaFromJson(
        body: String,
        baseUrl: String? = null,
    ): Meta? {
        val rootEl = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return null
        val obj = when {
            rootEl.isJsonObject -> {
                val top = rootEl.asJsonObject
                top.get("meta")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?: top.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?: top
            }
            else -> return null
        }
        return parseMetaObject(obj, baseUrl = baseUrl)
    }

    private fun parseMetaObject(
        obj: JsonObject,
        baseUrl: String? = null,
        fallbackType: String? = null,
        addonId: String? = null,
        addonName: String? = null,
    ): Meta? {
        val baseParsed = runCatching { HttpClients.gson.fromJson(obj, Meta::class.java) }.getOrNull()
            ?: Meta()
        val extractedTitle = firstNonBlankJsonString(
            obj,
            "name", "title", "original_name", "originalName", "original_title", "originalTitle", "label", "seriesName",
        )
        val extractedPoster = firstNonBlankJsonString(
            obj,
            "poster", "image", "imageUrl", "posterUrl", "poster_url", "poster_path", "posterPath", "thumb", "thumbnail", "cover", "coverUrl", "logo",
        )?.let { MediaImageUrl.normalizePoster(it, baseUrl) }
        val extractedBackdrop = firstNonBlankJsonString(
            obj,
            "background", "backdrop", "backdropUrl", "backdrop_url", "backdrop_path", "backdropPath", "banner",
        )?.let { MediaImageUrl.normalizeBackdrop(it, baseUrl) }

        val parsedVideos = if (baseParsed.safeVideos.isNotEmpty()) {
            baseParsed.safeVideos
        } else {
            val altArray = obj.getAsJsonArray("episodes") ?: obj.getAsJsonArray("videos")
            altArray?.mapIndexedNotNull { idx, item ->
                if (!item.isJsonObject) return@mapIndexedNotNull null
                val epObj = item.asJsonObject
                val vParsed = runCatching { HttpClients.gson.fromJson(epObj, Video::class.java) }.getOrNull()
                val epSeason = vParsed?.season
                    ?: firstIntJsonValue(epObj, "season", "seasonNumber", "season_number")
                val epNum = vParsed?.episode
                    ?: vParsed?.number
                    ?: firstIntJsonValue(epObj, "episode", "number", "episodeNumber", "episode_number")
                    ?: (idx + 1)
                val epTitle = vParsed?.title?.takeIf { it.isNotBlank() }
                    ?: vParsed?.name?.takeIf { it.isNotBlank() }
                    ?: firstNonBlankJsonString(epObj, "title", "name")
                val epThumb = (vParsed?.thumbnail?.takeIf { it.isNotBlank() }
                    ?: firstNonBlankJsonString(epObj, "thumbnail", "image", "poster", "still", "still_path", "stillPath"))
                    ?.let { MediaImageUrl.normalizeStill(it, baseUrl) }
                Video(
                    id = vParsed?.id?.takeIf { it.isNotBlank() }
                        ?: firstNonBlankJsonString(epObj, "id", "url"),
                    season = epSeason,
                    episode = epNum,
                    number = vParsed?.number ?: epNum,
                    title = epTitle,
                    name = vParsed?.name?.takeIf { it.isNotBlank() } ?: epTitle,
                    overview = vParsed?.overview?.takeIf { it.isNotBlank() }
                        ?: firstNonBlankJsonString(epObj, "overview", "description", "synopsis"),
                    thumbnail = epThumb,
                    released = vParsed?.released?.takeIf { it.isNotBlank() }
                        ?: firstNonBlankJsonString(epObj, "released", "airDate", "air_date"),
                )
            }.orEmpty()
        }

        val resolvedId = baseParsed.id.ifBlank {
            firstNonBlankJsonString(obj, "id", "imdb_id", "imdbId", "url").orEmpty()
        }
        val resolvedType = baseParsed.type.ifBlank {
            firstNonBlankJsonString(obj, "type") ?: fallbackType.orEmpty().ifBlank { "movie" }
        }
        val resolvedImdb = baseParsed.imdbId?.takeIf { it.isNotBlank() }
            ?: firstNonBlankJsonString(obj, "imdb_id", "imdbId")

        val baseCastMembers = baseParsed.safeCast.map { member ->
            member.copy(photo = MediaImageUrl.normalizeCastPhoto(member.photo, baseUrl))
        }
        val creditsCast = obj.get("credits")?.takeIf { it.isJsonObject }?.asJsonObject?.getAsJsonArray("cast")
            ?: obj.get("credits_cast")?.takeIf { it.isJsonArray }?.asJsonArray
        val altCast = obj.get("castDetails")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: creditsCast
            ?: obj.get("cast")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: obj.get("actors")?.takeIf { it.isJsonArray }?.asJsonArray
        val altCastMembers = altCast?.mapNotNull { el ->
            when {
                el.isJsonPrimitive -> el.asString.trim().takeIf { it.isNotBlank() }?.let { CastMember(name = it) }
                el.isJsonObject -> {
                    val cObj = el.asJsonObject
                    val cName = firstNonBlankJsonString(cObj, "name", "actor", "title") ?: return@mapNotNull null
                    val cRole = firstNonBlankJsonString(cObj, "character", "role", "characterName")
                    val cPhoto = firstNonBlankJsonString(cObj, "photo", "profilePath", "profile_path", "image", "avatar", "poster")
                        ?.let { MediaImageUrl.normalizeCastPhoto(it, baseUrl) }
                    CastMember(name = cName, character = cRole, photo = cPhoto)
                }
                else -> null
            }
        }.orEmpty()
        val extractedCast = when {
            baseCastMembers.isEmpty() -> altCastMembers
            altCastMembers.isEmpty() -> baseCastMembers
            else -> mergeCastLists(baseCastMembers, altCastMembers)
        }

        val resolvedBaseImage = baseParsed.image?.let { MediaImageUrl.normalizePoster(it, baseUrl) }
        val resolvedBasePoster = baseParsed.poster?.let { MediaImageUrl.normalizePoster(it, baseUrl) }
            ?: baseParsed.posterPath?.let { MediaImageUrl.normalizePoster(it, baseUrl) }
        val resolvedBaseBackdrop = baseParsed.background?.let { MediaImageUrl.normalizeBackdrop(it, baseUrl) }
            ?: baseParsed.backdrop?.let { MediaImageUrl.normalizeBackdrop(it, baseUrl) }
            ?: baseParsed.backdropPath?.let { MediaImageUrl.normalizeBackdrop(it, baseUrl) }

        return baseParsed.copy(
            id = resolvedId,
            imdbId = resolvedImdb,
            type = resolvedType,
            name = baseParsed.name?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }
                ?: extractedTitle
                ?: baseParsed.name,
            title = baseParsed.title?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }
                ?: extractedTitle
                ?: baseParsed.title,
            image = resolvedBaseImage ?: extractedPoster,
            poster = resolvedBasePoster ?: extractedPoster,
            background = resolvedBaseBackdrop ?: extractedBackdrop,
            addonId = baseParsed.addonId?.takeIf { it.isNotBlank() } ?: addonId,
            addonName = baseParsed.addonName?.takeIf { it.isNotBlank() } ?: addonName,
            cast = extractedCast,
            videos = parsedVideos,
        ).withNormalizedFallbackFields()
    }

    private fun firstNonBlankJsonString(obj: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val el: JsonElement = obj.get(key) ?: continue
            if (el.isJsonPrimitive) {
                val raw = runCatching { el.asString.trim() }.getOrNull()
                if (!raw.isNullOrBlank() && !raw.equals("Untitled", ignoreCase = true) && !raw.equals("null", ignoreCase = true)) {
                    return raw
                }
            }
        }
        return null
    }

    private fun firstIntJsonValue(obj: JsonObject, vararg keys: String): Int? {
        for (key in keys) {
            val el = obj.get(key) ?: continue
            if (el.isJsonPrimitive) {
                val parsed = runCatching { el.asInt }.getOrNull() ?: runCatching { el.asString.trim().toIntOrNull() }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return null
    }

    suspend fun fetchRawStreamsFromAddons(
        addons: List<AddonConfig>,
        type: String,
        streamId: String,
    ): List<Stream> = fetchRawStreamsWithStatus(addons, type, streamId, onStatus = {})

    suspend fun fetchRawStreamsWithStatus(
        addons: List<AddonConfig>,
        type: String,
        streamId: String,
        onStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
        forceRefresh: Boolean = false,
        isPrefetch: Boolean = false,
        allowAdultAddons: Boolean = false,
        allowNonAdultAddons: Boolean = true,
    ): List<Stream> = supervisorScope {
        val enabledAddons = addons.filter {
            val isAdult = isLikelyAdultAddon(it)
            it.enabled &&
                !it.id.equals("cinemeta", ignoreCase = true) &&
                !isYouTubioAddon(it) &&
                ((isAdult && allowAdultAddons) || (!isAdult && allowNonAdultAddons))
        }
        val encodedId = URLEncoder.encode(streamId, StandardCharsets.UTF_8.name()).replace("%3A", ":")

        enabledAddons.map { addon ->
            async {
                val start = System.currentTimeMillis()
                onStatus(AddonScanStatus(id = addon.id, name = addon.name, status = "loading"))
                try {
                    withTimeout(15_000L) {
                        val manifest = withTimeoutOrNull(4_000L) { fetchManifest(addon) }
                        val displayName = manifest?.name?.takeIf { it.isNotBlank() } ?: addon.name
                        val base = baseUrlOf(addon.manifestUrl)
                        val supportsStream = manifest == null || manifest.supportsResource("stream")
                        val types = manifest?.typesForResource("stream").orEmpty()
                        val resolvedReqType = when {
                            types.isEmpty() -> type
                            types.any { it.equals(type, ignoreCase = true) } -> type
                            type.equals("series", ignoreCase = true) && types.any { it.equals("tv", ignoreCase = true) } -> "tv"
                            else -> null
                        }
                        val prefixes = manifest?.idPrefixesForResource("stream").orEmpty()
                        val supportsPrefix = prefixes.isEmpty() || prefixes.any { streamId.startsWith(it, ignoreCase = true) }

                        if (!supportsStream || resolvedReqType == null || !supportsPrefix) {
                            val ms = System.currentTimeMillis() - start
                            AppLogger.streams("skip addon=${addon.id} supportsStream=$supportsStream reqType=$resolvedReqType supportsPrefix=$supportsPrefix (${ms}ms)")
                            onStatus(AddonScanStatus(id = addon.id, name = displayName, status = "empty", count = 0, latencyMs = ms))
                            emptyList()
                        } else {
                            val url = "$base/stream/$resolvedReqType/$encodedId.json"
                            val ttl = HttpCacheEngine.FetchTtl(
                                freshMs = PrefsStore.getStreamsFreshTtlMs(),
                                staleMs = PrefsStore.getStreamsStaleTtlMs(),
                            )
                            val cacheResult = HttpCacheRepository.cachedFetch(
                                key = "streams|${addon.id}|$resolvedReqType|$streamId",
                                kind = CacheKind.STREAMS,
                                ttl = ttl,
                                addonId = addon.id,
                                forceRefresh = forceRefresh,
                                timeoutMs = 14_000L,
                                alwaysRevalidateOnHit = !forceRefresh && !isPrefetch,
                                parser = { body ->
                                    runCatching { HttpClients.gson.fromJson(body, StreamsResponse::class.java)?.streams }.getOrNull()
                                },
                                onRefreshed = { freshStreams ->
                                    val refreshedMapped = freshStreams.map { st ->
                                        st.copy(
                                            addonId = st.addonId?.takeIf { it.isNotBlank() } ?: addon.id,
                                            addonName = st.addonName?.takeIf { it.isNotBlank() } ?: displayName,
                                            fromStaleCache = false,
                                        )
                                    }
                                    if (refreshedMapped.isNotEmpty()) {
                                        onStreamsBatch?.invoke(refreshedMapped)
                                        onStatus(
                                            AddonScanStatus(
                                                id = addon.id,
                                                name = displayName,
                                                status = "ok",
                                                count = refreshedMapped.size,
                                                latencyMs = System.currentTimeMillis() - start,
                                            )
                                        )
                                    }
                                },
                                fetcher = { existingEtag ->
                                    val http = HttpClients.getStringWithMeta(url, ifNoneMatch = existingEtag)
                                    when {
                                        http.notModified -> HttpCacheEngine.RawFetchPayload(body = "", notModified = true, etag = http.etag)
                                        http.isSuccess && !http.body.isNullOrBlank() -> {
                                            val parsed = runCatching {
                                                HttpClients.gson.fromJson(http.body, StreamsResponse::class.java)
                                            }.getOrNull()
                                            if (parsed != null) {
                                                HttpCacheEngine.RawFetchPayload(
                                                    body = http.body,
                                                    etag = http.etag,
                                                    isEmptyPayload = parsed.streams.isEmpty(),
                                                )
                                            } else null
                                        }
                                        else -> null
                                    }
                                },
                            )

                            val ms = System.currentTimeMillis() - start
                            if (cacheResult == null) {
                                AppLogger.streams("addon=${addon.id} host=${AppLogger.maskUrl(url)} status=error (${ms}ms)")
                                onStatus(
                                    AddonScanStatus(
                                        id = addon.id,
                                        name = displayName,
                                        status = "error",
                                        count = 0,
                                        latencyMs = ms,
                                        error = "Request failed",
                                    )
                                )
                                emptyList()
                            } else {
                                val mapped = cacheResult.value.map { st ->
                                    st.copy(
                                        addonId = st.addonId?.takeIf { it.isNotBlank() } ?: addon.id,
                                        addonName = st.addonName?.takeIf { it.isNotBlank() } ?: displayName,
                                        latencyMs = ms,
                                        fromStaleCache = cacheResult.isStale,
                                    )
                                }
                                AppLogger.streams("addon=${addon.id} host=${AppLogger.maskUrl(url)} status=${if (mapped.isNotEmpty()) "ok" else "empty"} cache=${cacheResult.status.name} count=${mapped.size} (${ms}ms)")
                                onStatus(
                                    AddonScanStatus(
                                        id = addon.id,
                                        name = displayName,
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
                        }
                    }
                } catch (_: TimeoutCancellationException) {
                    val ms = System.currentTimeMillis() - start
                    AppLogger.streams("addon=${addon.id} timed out after 15s")
                    onStatus(
                        AddonScanStatus(
                            id = addon.id,
                            name = addon.name,
                            status = "error",
                            count = 0,
                            latencyMs = ms,
                            error = "Timed out (15s)",
                        )
                    )
                    emptyList()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val ms = System.currentTimeMillis() - start
                    AppLogger.streamsError("addon=${addon.id} failed", e)
                    onStatus(
                        AddonScanStatus(
                            id = addon.id,
                            name = addon.name,
                            status = "error",
                            count = 0,
                            latencyMs = ms,
                            error = e.localizedMessage ?: "Failed",
                        )
                    )
                    emptyList()
                }
            }
        }.map { deferred -> runCatching { deferred.await() }.getOrDefault(emptyList()) }.flatten()
    }

    suspend fun fetchStreamsFromAddons(
        addons: List<AddonConfig>,
        type: String,
        streamId: String,
        onAddonFinished: (addonName: String, found: List<PlayableStream>) -> Unit = { _, _ -> },
    ): List<PlayableStream> {
        val raw = fetchRawStreamsFromAddons(addons, type, streamId)
        val mapped = raw.mapNotNull { toPlayableStream(it, it.addonName ?: "Stremio Addon") }
        onAddonFinished("Stremio", mapped)
        return mapped
    }

    fun toPlayableStream(stream: Stream, fallbackAddonName: String): PlayableStream? {
        val url = stream.url?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: stream.externalUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: return null

        val combined = listOfNotNull(
            stream.name,
            stream.title,
            stream.description,
            stream.codec,
            stream.sound,
            stream.behaviorHints?.filename,
            stream.behaviorHints?.audioCodec,
            stream.behaviorHints?.audio,
            url,
        ).joinToString(" ")

        val isHls = url.contains(".m3u8", ignoreCase = true)
        val preferMpv = !isHls && (
            stream.behaviorHints?.notWebReady == true ||
                vlcPreferredRegex.containsMatchIn(combined)
            )

        val qualityBadge = (stream.quality?.takeIf { it.isNotBlank() }
            ?: qualityRegex.find(combined)?.value
            ?: "HD").uppercase()

        val sizeBadge = stream.size?.takeIf { it.isNotBlank() }
            ?: sizeRegex.find(combined)?.value?.uppercase()

        val audioBadge = stream.sound?.takeIf { it.isNotBlank() }
            ?: audioRegex.find(combined)?.value

        val serverLabel = (stream.serverName
            ?: stream.addonName
            ?: stream.name?.lineSequence()?.firstOrNull()
            ?: fallbackAddonName)
            .replace("[CloudStream]", "", ignoreCase = true)
            .trim()
            .ifBlank { fallbackAddonName }

        val detailsLine = listOfNotNull(
            stream.title?.lineSequence()?.map { it.trim() }?.filter { it.isNotBlank() }?.joinToString(" • "),
            stream.description?.trim()?.takeIf { it.isNotBlank() },
        ).joinToString(" • ").ifBlank {
            stream.behaviorHints?.filename ?: url
        }

        return PlayableStream(
            url = url,
            headers = stream.behaviorHints?.proxyHeaders?.request.orEmpty(),
            preferMpv = preferMpv,
            isHls = isHls,
            serverLabel = serverLabel,
            qualityBadge = qualityBadge,
            sizeBadge = sizeBadge,
            audioBadge = audioBadge,
            detailsLine = detailsLine,
            sourceType = StreamSourceType.STREMIO_ADDON,
        )
    }

    companion object {
        private const val NS_MANIFEST = "addon_manifest"
        private const val NS_HEALTH = "addon_health"
        private const val NS_CATALOG_ITEMS = "addon_catalog_items"
        private const val MANIFEST_TTL_MS = 24L * 60L * 60L * 1000L
        private const val HEALTH_TTL_MS = 30L * 60L * 1000L
        const val META_PER_ADDON_TIMEOUT_MS = 6_000L

        private val SUBTITLE_ONLY_ADDON_IDS = setOf(
            "opensubtitles-v3",
            "subdl",
            "anysubs",
            "subsource",
            "community-subtitles",
            "gtsubs-translate",
        )

        private val ADULT_ADDON_KEYWORDS = listOf(
            "roxxy",
            "porn-tube",
            "onlyporn",
            "tb-adult",
            "cxxx",
            "hentai",
            "onlyfans",
            "nsfw",
            "adult",
            "porn",
        )

        fun isPromoStubMeta(meta: Meta): Boolean {
            val idLower = meta.id.trim().lowercase(java.util.Locale.US)
            val title = listOfNotNull(meta.name, meta.title).joinToString(" ").trim()
            val desc = meta.description.orEmpty().trim()
            val hay = "$idLower $title $desc".lowercase(java.util.Locale.US)
            if (hay.isBlank()) return true
            if (title.equals("Untitled", ignoreCase = true) && meta.safeVideos.isEmpty() && desc.isBlank()) {
                return true
            }
            if (idLower.contains("onboarding") || idLower.startsWith("bingecat")) {
                return true
            }
            val promoPhrases = listOf(
                "install ",
                "configure ",
                "configure addon",
                "open addon settings",
                "api key required",
                "invalid api key",
                "debrid",
                "real-debrid",
                "alldebrid",
                "premiumize",
                "buy premium",
                "subscribe to",
                "patreon.com",
                "buymeacoffee",
                "ko-fi.com",
                "not configured",
                "addon is not configured",
                "no metadata found",
                "please configure",
                "bingecat",
                "moafew",
                "ai assistant",
                "ai-generated movie",
                "personalized for you",
            )
            val looksPromo = promoPhrases.any { hay.contains(it) }
            val hasRealContent = meta.safeVideos.isNotEmpty() ||
                meta.safeCast.isNotEmpty() ||
                (!meta.poster.isNullOrBlank() && desc.length > 40 && !looksPromo)
            return looksPromo && !hasRealContent
        }
    }
}
