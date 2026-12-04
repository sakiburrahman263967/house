package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.AddonHealthItem
import com.sakib.mymoviehouse.data.model.AddonInfo
import com.sakib.mymoviehouse.data.model.AddonManifest
import com.sakib.mymoviehouse.data.model.AddonScanStatus
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.PlayableStream
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Local Stremio & Nuvio Addon Manager (100% on-device via OkHttp + SharedPreferences).
 * Nuvio addons follow the Stremio addon HTTP/JSON specification (`manifest.json`,
 * `/catalog/{type}/{id}.json`, `/meta/{type}/{id}.json`, `/stream/{type}/{id}.json`),
 * so both Stremio and Nuvio addons are supported natively without any external server.
 */
object StremioAddonManager {

    private val client = StremioAddonClient()

    fun normalizeManifestUrl(rawUrl: String): String {
        val clean = rawUrl.trim()
            .replace(Regex("^(?:stremio|nuvio)://", RegexOption.IGNORE_CASE), "https://")
        return LocalSourcesStore.normalizeManifestUrl(clean)
    }

    fun invalidateManifestCache(manifestUrl: String? = null) {
        client.invalidateManifestCache(manifestUrl?.let(::normalizeManifestUrl))
    }

    fun getInstalledAddons(): List<AddonInfo> {
        return LocalSourcesStore.getAddons().map { cfg ->
            AddonInfo(
                id = cfg.id,
                name = cfg.name,
                url = cfg.manifestUrl,
                enabled = cfg.enabled,
                builtin = cfg.builtin,
            )
        }
    }

    suspend fun fetchManifest(manifestUrl: String, forceRefresh: Boolean = false): AddonManifest? {
        val normalized = normalizeManifestUrl(manifestUrl)
        val tmp = AddonConfig(id = "lookup", name = "", manifestUrl = normalized)
        return client.fetchManifest(tmp, forceRefresh = forceRefresh)
    }

    suspend fun installAddon(rawUrl: String, customName: String? = null): AddonInfo {
        val normalized = normalizeManifestUrl(rawUrl)
        client.invalidateManifestCache(normalized)
        val manifest = fetchManifest(normalized, forceRefresh = true)
            ?: throw IllegalStateException("Unable to download valid manifest.json from ${AppLogger.maskUrl(normalized)}")

        val displayName = customName?.trim()?.takeIf { it.isNotBlank() }
            ?: manifest.name?.trim()?.takeIf { it.isNotBlank() }
            ?: normalized.substringAfter("://").substringBefore("/")

        val saved = LocalSourcesStore.addAddon(displayName, normalized)
        val newCatalogKeys = manifest.safeCatalogs
            .filterNot { it.isSearchRequired || isLikelyAdultCatalog(it, saved.id, displayName) }
            .map { "${saved.id}:${it.type}:${it.id}" }
        PrefsStore.appendHomeSectionsIfCustomized(newCatalogKeys)
        AppLogger.addon("installAddon saved id=${saved.id}, catalogs=${manifest.safeCatalogs.size}, autoEnabledKeys=${newCatalogKeys.size}")

        return AddonInfo(
            id = saved.id,
            name = saved.name,
            url = saved.manifestUrl,
            enabled = saved.enabled,
            builtin = saved.builtin,
            description = manifest.description,
            logo = manifest.logo,
        )
    }

    fun toggleAddon(id: String): AddonInfo {
        val toggled = LocalSourcesStore.toggleAddon(id)
            ?: throw IllegalStateException("Addon not found")
        client.invalidateManifestCache(toggled.manifestUrl)
        AppLogger.addon("toggleAddon id=${toggled.id} enabled=${toggled.enabled} host=${AppLogger.maskUrl(toggled.manifestUrl)}")
        return AddonInfo(
            id = toggled.id,
            name = toggled.name,
            url = toggled.manifestUrl,
            enabled = toggled.enabled,
            builtin = toggled.builtin,
        )
    }

    fun removeAddon(id: String): Boolean {
        val existing = LocalSourcesStore.getAddons().firstOrNull { it.id == id }
        val removed = LocalSourcesStore.removeAddon(id)
        if (removed) {
            client.invalidateManifestCache(existing?.manifestUrl)
            AppLogger.addon("removeAddon id=$id cache invalidated")
        }
        return removed
    }

    suspend fun checkHealth(forceRefresh: Boolean = false): List<AddonHealthItem> =
        client.checkAddonsHealth(LocalSourcesStore.getAddons(), forceRefresh = forceRefresh)

    suspend fun refreshAllManifests(): List<AddonInfo> {
        client.invalidateManifestCache(null)
        val updated = LocalSourcesStore.getAddons().map { cfg ->
            val manifest = runCatching { client.fetchManifest(cfg, forceRefresh = true) }.getOrNull()
            if (manifest != null && !manifest.name.isNullOrBlank() && cfg.name.isBlank()) {
                cfg.copy(name = manifest.name)
            } else {
                cfg
            }
        }
        LocalSourcesStore.saveAddons(updated)
        AppLogger.addon("refreshAllManifests -> refreshed ${updated.size} addons")
        return getInstalledAddons()
    }

    private fun isLikelyAdultCatalog(cat: Catalog, addonId: String, addonName: String): Boolean {
        val text = "$addonId $addonName ${cat.name} ${cat.id}".lowercase()
        val adultKeywords = listOf(
            "cxxx", "adult", "porn", "xvideo", "xnxx", "jav", "superjav",
            "hentai", "cam4", "ptube", "eporner", "xhamster", "perverzija",
            "actionview", "desisins", "film1k", "aznude", "erotic", "nude", "nsfw"
        )
        return adultKeywords.any { text.contains(it) } ||
            cat.safeGenres.any { it.contains("adult", true) || it.contains("erotica", true) || it.contains("nsfw", true) }
    }

    suspend fun fetchCatalogDefinitions(forceRefresh: Boolean = false): List<Catalog> =
        client.fetchAllCatalogDefinitions(LocalSourcesStore.getAddons(), forceRefresh = forceRefresh)

    suspend fun fetchAddonHomeCatalogs(forceRefresh: Boolean = false): List<Catalog> =
        client.fetchAddonHomeCatalogs(LocalSourcesStore.getAddons(), forceRefresh = forceRefresh)

    suspend fun fetchCatalog(
        addonId: String,
        type: String,
        catalogId: String,
        extra: Map<String, String> = emptyMap(),
        forceRefresh: Boolean = false,
    ): List<Meta> {
        val enabledAddons = LocalSourcesStore.getAddons().filter { it.enabled }
        var addon = enabledAddons.firstOrNull {
            it.id.equals(addonId, ignoreCase = true) || it.manifestUrl.contains(addonId, ignoreCase = true)
        }
        if (addon == null) {
            for (a in enabledAddons) {
                val m = client.fetchManifest(a)
                if (m?.id.equals(addonId, ignoreCase = true)) {
                    addon = a
                    break
                }
            }
        }
        if (addon == null) return emptyList()
        return client.fetchCatalogItems(addon, type, catalogId, extra, forceRefresh = forceRefresh)
    }

    suspend fun fetchMetaFromAddons(type: String, id: String): Meta? = coroutineScope {
        val enabledAddons = LocalSourcesStore.getAddons().filter { it.enabled }
        val results = enabledAddons.map { addon ->
            async {
                val res = withTimeoutOrNull(8_000L) {
                    runCatching { client.fetchMetaFromAddon(addon, type, id) }.getOrNull()
                }
                addon to res
            }
        }.awaitAll().mapNotNull { (addon, meta) ->
            meta?.let { addon to it }
        }.toMutableList()

        val baseId = id.substringBefore(":")
        val isSeries = type.equals("series", ignoreCase = true) || type.equals("tv", ignoreCase = true)
        val distinctPositiveSeasons = results.flatMap { it.second.safeVideos }
            .mapNotNull { it.season }
            .filter { it > 0 }
            .distinct()
        val cinemetaLookupId = baseId.takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: results.firstNotNullOfOrNull { it.second.imdbId?.takeIf { s -> s.startsWith("tt", ignoreCase = true) } }
        val alreadyHasCinemeta = results.any {
            it.first.id.equals("cinemeta", ignoreCase = true) ||
                it.first.manifestUrl.contains("cinemeta", ignoreCase = true)
        }
        if (isSeries && cinemetaLookupId != null && !alreadyHasCinemeta && distinctPositiveSeasons.size <= 1) {
            val cinemetaFallback = withTimeoutOrNull(8_000L) {
                runCatching { client.fetchCinemetaMeta("series", cinemetaLookupId) }.getOrNull()
            }
            if (cinemetaFallback != null) {
                results.add(
                    AddonConfig(
                        id = "cinemeta",
                        name = "Cinemeta",
                        manifestUrl = "https://v3-cinemeta.strem.io/manifest.json",
                        enabled = true,
                        builtin = true,
                    ) to cinemetaFallback
                )
            }
        }

        if (results.isEmpty()) return@coroutineScope null

        val primaryPair = results.first()
        val primary = primaryPair.second
        val mergedVideos = results.flatMap { it.second.safeVideos }
            .sortedByDescending {
                val hasTitle = !it.title.isNullOrBlank() || !it.name.isNullOrBlank()
                val hasThumb = !it.thumbnail.isNullOrBlank()
                (if (hasTitle) 2 else 0) + (if (hasThumb) 1 else 0)
            }
            .distinctBy { "${it.season ?: 1}:${it.episode ?: it.number ?: 0}" }
            .sortedWith(
                compareBy<com.sakib.mymoviehouse.data.model.Video> { it.season ?: 1 }
                    .thenBy { it.episode ?: it.number ?: 0 }
            )
        val mergedSeasons = results.flatMap { it.second.safeSeasons }
            .sortedWith(
                compareByDescending<com.sakib.mymoviehouse.data.model.Season> { it.episodeCount }
                    .thenByDescending { if (!it.name.isNullOrBlank()) 1 else 0 }
            )
            .distinctBy { it.seasonNumber }
            .sortedWith(
                compareBy<com.sakib.mymoviehouse.data.model.Season> { if (it.seasonNumber > 0) 0 else 1 }
                    .thenBy { it.seasonNumber }
            )
        val mergedTrailers = results.flatMap { it.second.safeTrailers }
            .distinctBy { it.source?.trim().orEmpty() }
            .filter { !it.source.isNullOrBlank() }

        val merged = primary.copy(
            imdbId = primary.imdbId?.takeIf { it.isNotBlank() }
                ?: results.firstNotNullOfOrNull { it.second.imdbId?.takeIf { s -> s.isNotBlank() } },
            tmdbId = primary.tmdbId ?: results.firstNotNullOfOrNull { it.second.tmdbId },
            poster = primary.poster?.takeIf { it.isNotBlank() }
                ?: results.firstNotNullOfOrNull { it.second.poster?.takeIf { s -> s.isNotBlank() } },
            background = primary.background?.takeIf { it.isNotBlank() }
                ?: primary.backdrop?.takeIf { it.isNotBlank() }
                ?: results.firstNotNullOfOrNull {
                    it.second.background?.takeIf { s -> s.isNotBlank() }
                        ?: it.second.backdrop?.takeIf { s -> s.isNotBlank() }
                },
            description = primary.description?.takeIf { it.isNotBlank() }
                ?: results.firstNotNullOfOrNull { it.second.description?.takeIf { s -> s.isNotBlank() } },
            genres = primary.safeGenres.ifEmpty {
                results.firstNotNullOfOrNull { it.second.safeGenres.takeIf { g -> g.isNotEmpty() } }.orEmpty()
            },
            cast = primary.safeCast.ifEmpty {
                results.firstNotNullOfOrNull { it.second.safeCast.takeIf { c -> c.isNotEmpty() } }.orEmpty()
            },
            director = primary.safeDirector.ifEmpty {
                results.firstNotNullOfOrNull { it.second.safeDirector.takeIf { d -> d.isNotEmpty() } }.orEmpty()
            },
            seasons = mergedSeasons,
            videos = mergedVideos,
            trailers = mergedTrailers,
        )

        val seasonSummary = mergedVideos.groupBy { it.season ?: 1 }.toSortedMap()
            .entries.joinToString(",") { (s, list) -> "S$s=${list.size}" }
        AppLogger.addon("META merged id=$id type=$type addonsHit=${results.size} primary=${primaryPair.first.name} videos=${mergedVideos.size} seasons=[$seasonSummary] trailers=${mergedTrailers.size}")
        merged
    }

    suspend fun searchEnabledAddons(query: String): List<Meta> =
        client.searchEnabledAddons(LocalSourcesStore.getAddons(), query)

    suspend fun fetchCinemetaCatalogs(): List<Catalog> =
        fetchAddonHomeCatalogs().filter {
            it.addonId.equals("cinemeta", ignoreCase = true) ||
                it.baseUrl?.contains("cinemeta", ignoreCase = true) == true
        }

    suspend fun searchCinemeta(query: String): List<Meta> =
        searchEnabledAddons(query)

    suspend fun fetchCinemetaMeta(type: String, id: String): Meta? =
        client.fetchCinemetaMeta(type, id)

    suspend fun fetchRawStreams(type: String, streamId: String): List<Stream> =
        client.fetchRawStreamsFromAddons(LocalSourcesStore.getAddons(), type, streamId)

    suspend fun fetchRawStreamsWithStatus(
        type: String,
        streamId: String,
        onStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
    ): List<Stream> = client.fetchRawStreamsWithStatus(LocalSourcesStore.getAddons(), type, streamId, onStatus, onStreamsBatch)

    suspend fun fetchStreamsFromSingleAddon(
        addonId: String,
        type: String,
        streamId: String,
        onStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
    ): List<Stream> {
        val target = LocalSourcesStore.getAddons().filter { it.id == addonId && it.enabled }
        if (target.isEmpty()) return emptyList()
        return client.fetchRawStreamsWithStatus(target, type, streamId, onStatus, onStreamsBatch)
    }

    suspend fun fetchPlayableStreams(type: String, streamId: String): List<PlayableStream> =
        client.fetchStreamsFromAddons(LocalSourcesStore.getAddons(), type, streamId)
}
