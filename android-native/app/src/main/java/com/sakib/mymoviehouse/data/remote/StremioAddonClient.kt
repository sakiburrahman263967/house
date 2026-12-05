package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.AddonHealthItem
import com.sakib.mymoviehouse.data.model.AddonManifest
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CatalogResponse
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.MetaResponse
import com.sakib.mymoviehouse.data.model.PlayableStream
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.StreamSourceType
import com.sakib.mymoviehouse.data.model.StreamsResponse
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct on-device Stremio & Nuvio Addon client using OkHttp + Gson (no Node.js proxy needed).
 * Fetches manifest.json, browseable catalogs, search catalogs, Cinemeta metadata,
 * addon latency health, and playable streams directly from addon endpoints.
 */
class StremioAddonClient {

    private data class CachedManifest(val manifest: AddonManifest, val timestamp: Long)

    private val manifestCache = ConcurrentHashMap<String, CachedManifest>()
    private val qualityRegex = Regex("(4K|2160p|1440p|1080p|720p|480p|360p|UHD|FHD|HD|SD)", RegexOption.IGNORE_CASE)
    private val sizeRegex = Regex("(\\d+(?:\\.\\d+)?\\s*(?:GB|MB|GiB|MiB))", RegexOption.IGNORE_CASE)
    private val audioRegex = Regex("(Atmos|DDP5\\.1|EAC3|AC3|DTS-HD|DTS|TrueHD|AAC|5\\.1|7\\.1|Dual Audio|Multi Audio)", RegexOption.IGNORE_CASE)
    private val vlcPreferredRegex = Regex(
        "(\\.mkv(\\b|\\?)|\\.avi(\\b|\\?)|\\.ts(\\b|\\?)|\\bac3\\b|\\be-?ac3\\b|\\bddp\\b|\\bdd\\+|\\bdts(-hd)?\\b|\\btruehd\\b|\\bhevc\\b|\\bh\\.?265\\b|\\bx265\\b)",
        RegexOption.IGNORE_CASE
    )

    private fun baseUrlOf(manifestUrl: String): String =
        manifestUrl.trim().trimEnd('/').replace(Regex("/manifest\\.json$", RegexOption.IGNORE_CASE), "")

    fun invalidateManifestCache(manifestUrl: String? = null) {
        if (manifestUrl.isNullOrBlank()) {
            val size = manifestCache.size
            manifestCache.clear()
            PersistentApiCache.invalidateNamespace(NS_MANIFEST)
            PersistentApiCache.invalidateNamespace(NS_CATALOG_ITEMS)
            AppLogger.addon("manifestCache cleared (entries=$size)")
        } else {
            val clean = manifestUrl.trim()
            manifestCache.remove(clean)
            val base = baseUrlOf(clean)
            manifestCache.remove(base)
            manifestCache.remove("$base/manifest.json")
            PersistentApiCache.invalidate(NS_MANIFEST, clean)
            if (base != clean) {
                PersistentApiCache.invalidate(NS_MANIFEST, "$base/manifest.json")
            }
            AppLogger.addon("manifestCache invalidated host=${AppLogger.maskUrl(clean)}")
        }
    }

    suspend fun fetchManifest(addon: AddonConfig, forceRefresh: Boolean = false): AddonManifest? {
        val now = System.currentTimeMillis()
        var staleDiskFallback: AddonManifest? = null
        if (!forceRefresh) {
            manifestCache[addon.manifestUrl]?.let {
                if (now - it.timestamp < MANIFEST_TTL_MS) return it.manifest
                staleDiskFallback = it.manifest
            }
            PersistentApiCache.get(
                namespace = NS_MANIFEST,
                key = addon.manifestUrl,
                clazz = AddonManifest::class.java,
                allowStale = true,
            )?.let { cached ->
                if (!cached.isExpired) {
                    manifestCache[addon.manifestUrl] = CachedManifest(cached.value, cached.savedAtMs)
                    return cached.value
                }
                staleDiskFallback = cached.value
            }
        }
        return try {
            val manifest = HttpClients.getJson<AddonManifest>(addon.manifestUrl)
                ?: return staleDiskFallback
            manifestCache[addon.manifestUrl] = CachedManifest(manifest, now)
            PersistentApiCache.put(NS_MANIFEST, addon.manifestUrl, manifest, MANIFEST_TTL_MS)
            AppLogger.addon("fetchManifest ok name=${manifest.name ?: addon.name} catalogs=${manifest.safeCatalogs.size} host=${AppLogger.maskUrl(addon.manifestUrl)}")
            manifest
        } catch (e: Exception) {
            AppLogger.addonError("fetchManifest failed host=${AppLogger.maskUrl(addon.manifestUrl)}: ${e.localizedMessage}", e)
            staleDiskFallback
        }
    }

    suspend fun checkAddonsHealth(
        addons: List<AddonConfig>,
        forceRefresh: Boolean = false,
    ): List<AddonHealthItem> = coroutineScope {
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
        }.awaitAll()
    }

    suspend fun fetchAllCatalogDefinitions(
        addons: List<AddonConfig>,
        forceRefresh: Boolean = false,
    ): List<Catalog> = coroutineScope {
        addons.filter { it.enabled }.map { addon ->
            async {
                val manifest = fetchManifest(addon, forceRefresh = forceRefresh) ?: return@async emptyList()
                val label = manifest.name?.takeIf { it.isNotBlank() } ?: addon.name
                val base = baseUrlOf(addon.manifestUrl)
                manifest.safeCatalogs
                    .distinctBy { "${it.type}:${it.id}" }
                    .map { cat ->
                        val catTitle = cat.name.takeIf { it.isNotBlank() }
                            ?: "${cat.id.replaceFirstChar { c -> c.uppercase() }} (${cat.type})"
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
                        )
                    }
            }
        }.awaitAll().flatten()
    }

    /**
     * Fetches Home catalog rows EXCLUSIVELY from the manifests of enabled Stremio/Nuvio addons.
     * Works completely independently of TMDB API keys and never mixes external default sources.
     */
    suspend fun fetchAddonHomeCatalogs(
        addons: List<AddonConfig>,
        forceRefresh: Boolean = false,
    ): List<Catalog> = coroutineScope {
        val enabled = addons.filter { it.enabled }
        if (enabled.isEmpty()) {
            AppLogger.addon("fetchAddonHomeCatalogs skipped (0 enabled addons)")
            return@coroutineScope emptyList()
        }

        val rows = enabled.map { addon ->
            async {
                val manifest = fetchManifest(addon, forceRefresh = forceRefresh) ?: return@async emptyList()
                val label = manifest.name?.takeIf { it.isNotBlank() } ?: addon.name
                val base = baseUrlOf(addon.manifestUrl)
                val browseableDefs = manifest.safeCatalogs
                    .filter { !it.hasRequiredExtra }
                    .distinctBy { "${it.type}:${it.id}" }
                    .take(12)

                browseableDefs.map { cat ->
                    async {
                        val items = fetchCatalogItems(
                            addon = addon,
                            type = cat.type,
                            catalogId = cat.id,
                            forceRefresh = forceRefresh,
                        ).take(25).map { meta ->
                            meta.copy(
                                type = meta.type.ifBlank { cat.type },
                                addonId = meta.addonId ?: addon.id,
                                addonName = meta.addonName ?: label,
                            )
                        }
                        if (items.isEmpty()) return@async null
                        val catTitle = cat.name.takeIf { it.isNotBlank() }
                            ?: "${cat.id.replaceFirstChar { c -> c.uppercase() }} (${cat.type})"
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
                        )
                    }
                }.awaitAll().filterNotNull()
            }
        }.awaitAll().flatten()
        AppLogger.addon("fetchAddonHomeCatalogs -> enabledAddons=${enabled.size}, rows=${rows.size}")
        rows
    }

    suspend fun fetchCatalogItems(
        addon: AddonConfig,
        type: String,
        catalogId: String,
        extra: Map<String, String> = emptyMap(),
        forceRefresh: Boolean = false,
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
        val cacheKey = "${addon.id}|$url"
        var staleFallback: List<Meta>? = null
        if (!forceRefresh) {
            PersistentApiCache.getTyped<List<Meta>>(
                namespace = NS_CATALOG_ITEMS,
                key = cacheKey,
                allowStale = true,
            )?.let { cached ->
                if (!cached.isExpired && cached.value.isNotEmpty()) {
                    return cached.value
                }
                if (cached.value.isNotEmpty()) staleFallback = cached.value
            }
        }
        return try {
            val metas = HttpClients.getJson<CatalogResponse>(url)?.metas.orEmpty()
            if (metas.isNotEmpty()) {
                PersistentApiCache.put(NS_CATALOG_ITEMS, cacheKey, metas, CATALOG_TTL_MS)
                metas
            } else {
                staleFallback.orEmpty()
            }
        } catch (_: Exception) {
            staleFallback.orEmpty()
        }
    }

    suspend fun searchEnabledAddons(addons: List<AddonConfig>, query: String): List<Meta> = coroutineScope {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@coroutineScope emptyList()
        val enabled = addons.filter { it.enabled }
        if (enabled.isEmpty()) return@coroutineScope emptyList()
        val encoded = URLEncoder.encode(cleanQuery, StandardCharsets.UTF_8.name())

        enabled.map { addon ->
            async {
                val manifest = fetchManifest(addon) ?: return@async emptyList()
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
                            HttpClients.getJson<CatalogResponse>(
                                "$base/catalog/$cleanType/$cleanCatId/search=$encoded.json"
                            )?.metas.orEmpty().map { m ->
                                m.copy(
                                    type = m.type.ifBlank { cat.type },
                                    addonId = m.addonId ?: addon.id,
                                    addonName = m.addonName ?: label,
                                )
                            }
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                }.awaitAll().flatten()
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
                    val res = HttpClients.getJson<CatalogResponse>("$base/catalog/$type/$catId.json")
                    val metas = res?.metas?.take(20).orEmpty()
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
                try {
                    HttpClients.getJson<CatalogResponse>(
                        "https://v3-cinemeta.strem.io/catalog/$type/top/search=$encoded.json"
                    )?.metas.orEmpty().map { m ->
                        if (m.type.isBlank()) m.copy(type = type) else m
                    }
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }.awaitAll().flatten().take(24)
    }

    suspend fun fetchCinemetaMeta(type: String, id: String): Meta? {
        val baseId = id.substringBefore(":")
        if (!baseId.startsWith("tt")) return null
        return try {
            val encodedId = URLEncoder.encode(baseId, StandardCharsets.UTF_8.name())
            HttpClients.getJson<MetaResponse>("https://v3-cinemeta.strem.io/meta/$type/$encodedId.json")?.meta
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchMetaFromAddon(addon: AddonConfig, type: String, id: String): Meta? {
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
        return try {
            HttpClients.getJson<MetaResponse>("$base/meta/$encodedType/$encodedId.json")?.meta
        } catch (_: Exception) {
            null
        }
    }

    suspend fun fetchRawStreamsFromAddons(
        addons: List<AddonConfig>,
        type: String,
        streamId: String,
    ): List<Stream> = fetchRawStreamsWithStatus(addons, type, streamId, onStatus = {}) {}

    suspend fun fetchRawStreamsWithStatus(
        addons: List<AddonConfig>,
        type: String,
        streamId: String,
        onStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
    ): List<Stream> = coroutineScope {
        val enabledAddons = addons.filter { it.enabled && !it.id.equals("cinemeta", ignoreCase = true) }
        val encodedId = URLEncoder.encode(streamId, StandardCharsets.UTF_8.name()).replace("%3A", ":")

        enabledAddons.map { addon ->
            async {
                val start = System.currentTimeMillis()
                onStatus(AddonScanStatus(id = addon.id, name = addon.name, status = "loading"))
                try {
                    withTimeout(15_000L) {
                        val manifest = fetchManifest(addon)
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
                            val (ok, _, bodyOrError) = HttpClients.timedGetString(url)
                            val ms = System.currentTimeMillis() - start
                            if (!ok) {
                                val err = bodyOrError ?: "Request failed"
                                AppLogger.streams("addon=${addon.id} host=${AppLogger.maskUrl(url)} status=error err=$err (${ms}ms)")
                                onStatus(
                                    AddonScanStatus(
                                        id = addon.id,
                                        name = displayName,
                                        status = "error",
                                        count = 0,
                                        latencyMs = ms,
                                        error = err,
                                    )
                                )
                                emptyList()
                            } else {
                                val resp = runCatching {
                                    bodyOrError?.let { HttpClients.gson.fromJson(it, StreamsResponse::class.java) }
                                }.getOrNull()
                                val mapped = resp?.streams.orEmpty().map { st ->
                                    st.copy(
                                        addonId = st.addonId?.takeIf { it.isNotBlank() } ?: addon.id,
                                        addonName = st.addonName?.takeIf { it.isNotBlank() } ?: displayName,
                                        latencyMs = ms,
                                    )
                                }
                                AppLogger.streams("addon=${addon.id} host=${AppLogger.maskUrl(url)} status=${if (mapped.isNotEmpty()) "ok" else "empty"} count=${mapped.size} (${ms}ms)")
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
        }.awaitAll().flatten()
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
        val preferLibVlc = !isHls && (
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
            preferLibVlc = preferLibVlc,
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
        private const val CATALOG_TTL_MS = 6L * 60L * 60L * 1000L
    }
}
