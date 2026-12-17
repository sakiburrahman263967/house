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
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.Video
import com.sakib.mymoviehouse.data.model.mergeCastLists
import com.sakib.mymoviehouse.util.AppLogger
import com.sakib.mymoviehouse.util.MediaImageUrl
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Local Stremio & Nuvio Addon Manager (100% on-device via OkHttp + SharedPreferences + http_cache).
 * Uses parallel per-addon 6s timeouts and first-useful-result progressive Meta emission so slow
 * addons never block Series or Movie detail screens.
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
        client.invalidateManifestCacheAsync(null)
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
        var manifestMaxAge: Long? = null
        if (addon == null) {
            for (a in enabledAddons) {
                val m = client.fetchManifest(a)
                if (m?.id.equals(addonId, ignoreCase = true)) {
                    addon = a
                    manifestMaxAge = m?.safeCatalogs?.firstOrNull { it.id == catalogId && it.type == type }?.cacheMaxAge
                        ?: m?.cacheMaxAge
                    break
                }
            }
        } else {
            val m = client.fetchManifest(addon)
            manifestMaxAge = m?.safeCatalogs?.firstOrNull { it.id == catalogId && it.type == type }?.cacheMaxAge
                ?: m?.cacheMaxAge
        }
        if (addon == null) return emptyList()
        return client.fetchCatalogItems(
            addon = addon,
            type = type,
            catalogId = catalogId,
            extra = extra,
            forceRefresh = forceRefresh,
            cacheMaxAgeSec = manifestMaxAge,
        )
    }

    /**
     * Progressive Meta fetch: runs ALL enabled addons (plus Cinemeta when `tt...` IMDb ID)
     * in parallel with a 6s per-addon timeout, invoking [onPartial] immediately when the FIRST
     * useful result arrives and progressively upgrading the merged Meta as richer responses arrive.
     */
    suspend fun fetchMetaProgressive(
        type: String,
        id: String,
        forceRefresh: Boolean = false,
        onPartial: suspend (Meta) -> Unit,
    ): Meta? {
        val enabledAddons = LocalSourcesStore.getAddons().filter {
            it.enabled && !it.id.equals("bingecat-ai", ignoreCase = true)
        }
        val baseId = id.substringBefore(":")
        val tasks: List<Pair<AddonConfig, suspend () -> Meta?>> = buildList {
            enabledAddons.forEach { addon ->
                add(
                    addon to suspend {
                        client.fetchMetaFromAddon(addon, type, id, forceRefresh = forceRefresh)
                    }
                )
            }
            val hasCinemeta = enabledAddons.any {
                it.id.equals("cinemeta", ignoreCase = true) || it.manifestUrl.contains("cinemeta", ignoreCase = true)
            }
            if (!hasCinemeta && baseId.startsWith("tt", ignoreCase = true)) {
                val cinemetaCfg = AddonConfig(
                    id = "cinemeta",
                    name = "Cinemeta",
                    manifestUrl = "https://v3-cinemeta.strem.io/manifest.json",
                    enabled = true,
                    builtin = true,
                )
                add(
                    cinemetaCfg to suspend {
                        client.fetchCinemetaMeta(type, baseId, forceRefresh = forceRefresh)
                    }
                )
            }
        }
        return mergeProgressiveMetaTasks(
            id = id,
            type = type,
            tasks = tasks,
            perAddonTimeoutMs = StremioAddonClient.META_PER_ADDON_TIMEOUT_MS,
            onPartial = onPartial,
        )
    }

    suspend fun fetchMetaFromAddons(type: String, id: String, forceRefresh: Boolean = false): Meta? =
        fetchMetaProgressive(type = type, id = id, forceRefresh = forceRefresh, onPartial = {})

    internal suspend fun mergeProgressiveMetaTasks(
        id: String,
        type: String,
        tasks: List<Pair<AddonConfig, suspend () -> Meta?>>,
        perAddonTimeoutMs: Long = StremioAddonClient.META_PER_ADDON_TIMEOUT_MS,
        onPartial: suspend (Meta) -> Unit,
    ): Meta? = coroutineScope {
        if (tasks.isEmpty()) return@coroutineScope null
        val channel = Channel<Pair<AddonConfig, Meta?>>(capacity = tasks.size)
        for ((addon, block) in tasks) {
            launch {
                val res = withTimeoutOrNull(perAddonTimeoutMs) {
                    runCatching { block() }.getOrNull()
                }
                channel.send(addon to res)
            }
        }

        val collected = mutableListOf<Pair<AddonConfig, Meta>>()
        var latestMerged: Meta? = null
        var emittedCount = 0

        repeat(tasks.size) {
            val (addon, meta) = channel.receive()
            if (meta != null && !StremioAddonClient.isPromoStubMeta(meta)) {
                collected.add(addon to meta)
                val mergedNow = mergeMetaResults(collected)
                val shouldEmit = latestMerged == null || isMeaningfullyRicher(latestMerged!!, mergedNow)
                latestMerged = mergedNow
                if (shouldEmit) {
                    emittedCount++
                    onPartial(mergedNow)
                }
            }
        }
        channel.close()

        val finalMerged = latestMerged ?: return@coroutineScope null
        val seasonSummary = finalMerged.safeVideos.groupBy { it.season ?: 1 }.toSortedMap()
            .entries.joinToString(",") { (s, list) -> "S$s=${list.size}" }
        AppLogger.addon("META progressive id=$id type=$type addonsHit=${collected.size} emissions=$emittedCount videos=${finalMerged.safeVideos.size} seasons=[$seasonSummary]")
        finalMerged
    }

    internal fun mergeMetaResults(results: List<Pair<AddonConfig, Meta>>): Meta {
        val cleanResults = results.filterNot { (_, m) -> StremioAddonClient.isPromoStubMeta(m) }
            .ifEmpty { results }
        val primary = cleanResults.firstOrNull { (addon, _) ->
            addon.id.equals("cinemeta", ignoreCase = true) ||
                addon.manifestUrl.contains("cinemeta", ignoreCase = true)
        }?.second ?: cleanResults.first().second
        val mergedVideos = cleanResults.flatMap { (addon, meta) ->
            val isCinemeta = addon.id.equals("cinemeta", ignoreCase = true) ||
                addon.manifestUrl.contains("cinemeta", ignoreCase = true)
            meta.safeVideos.map { v -> isCinemeta to v }
        }
            .sortedByDescending { (isCinemeta, v) ->
                val hasTitle = !v.title.isNullOrBlank() || !v.name.isNullOrBlank()
                val hasThumb = !v.thumbnail.isNullOrBlank()
                val hasTtId = v.id?.startsWith("tt", ignoreCase = true) == true
                (if (isCinemeta) 4 else 0) +
                    (if (hasTtId) 2 else 0) +
                    (if (hasTitle) 2 else 0) +
                    (if (hasThumb) 1 else 0)
            }
            .map { it.second }
            .distinctBy { "${it.season ?: 1}:${it.episode ?: it.number ?: 0}" }
            .sortedWith(
                compareBy<Video> { it.season ?: 1 }
                    .thenBy { it.episode ?: it.number ?: 0 }
            )
        val mergedSeasons = cleanResults.flatMap { it.second.safeSeasons }
            .sortedWith(
                compareByDescending<Season> { it.episodeCount }
                    .thenByDescending { if (!it.name.isNullOrBlank()) 1 else 0 }
            )
            .distinctBy { it.seasonNumber }
            .sortedWith(
                compareBy<Season> { if (it.seasonNumber > 0) 0 else 1 }
                    .thenBy { it.seasonNumber }
            )
        val mergedTrailers = cleanResults.flatMap { it.second.safeTrailers }
            .distinctBy { it.source?.trim().orEmpty() }
            .filter { !it.source.isNullOrBlank() }

        val mergedTitle = primary.validTitleOrNull
            ?: cleanResults.firstNotNullOfOrNull { it.second.validTitleOrNull }
        val mergedPoster = primary.bestPoster
            ?: cleanResults.firstNotNullOfOrNull { it.second.bestPoster }
        return primary.copy(
            imdbId = primary.imdbId?.takeIf { it.isNotBlank() }
                ?: cleanResults.firstNotNullOfOrNull { it.second.imdbId?.takeIf { s -> s.isNotBlank() } },
            tmdbId = primary.tmdbId ?: cleanResults.firstNotNullOfOrNull { it.second.tmdbId },
            name = mergedTitle ?: primary.name,
            title = primary.title?.takeIf { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }
                ?: mergedTitle
                ?: primary.title,
            poster = mergedPoster ?: primary.poster,
            background = primary.background?.let { MediaImageUrl.normalizeBackdrop(it) }
                ?: primary.backdrop?.let { MediaImageUrl.normalizeBackdrop(it) }
                ?: primary.backdropPath?.let { MediaImageUrl.normalizeBackdrop(it) }
                ?: cleanResults.firstNotNullOfOrNull { it.second.bestBackdrop },
            description = primary.description?.takeIf { it.isNotBlank() }
                ?: cleanResults.firstNotNullOfOrNull { it.second.description?.takeIf { s -> s.isNotBlank() } },
            genres = primary.safeGenres.ifEmpty {
                cleanResults.firstNotNullOfOrNull { it.second.safeGenres.takeIf { g -> g.isNotEmpty() } }.orEmpty()
            },
            cast = cleanResults.fold(primary.safeCast) { acc, (_, meta) ->
                mergeCastLists(acc, meta.safeCast)
            },
            director = primary.safeDirector.ifEmpty {
                cleanResults.firstNotNullOfOrNull { it.second.safeDirector.takeIf { d -> d.isNotEmpty() } }.orEmpty()
            },
            seasons = mergedSeasons,
            videos = mergedVideos,
            trailers = mergedTrailers,
        )
    }

    private fun isMeaningfullyRicher(prev: Meta, next: Meta): Boolean {
        return next.safeVideos.size > prev.safeVideos.size ||
            next.safeSeasons.size > prev.safeSeasons.size ||
            (prev.safeCast.isEmpty() && next.safeCast.isNotEmpty()) ||
            next.safeCast.count { !it.bestPhoto.isNullOrBlank() } > prev.safeCast.count { !it.bestPhoto.isNullOrBlank() } ||
            (prev.description.isNullOrBlank() && !next.description.isNullOrBlank()) ||
            (prev.background.isNullOrBlank() && !next.background.isNullOrBlank()) ||
            next.safeTrailers.size > prev.safeTrailers.size
    }

    suspend fun searchEnabledAddons(query: String): List<Meta> =
        client.searchEnabledAddons(LocalSourcesStore.getAddons(), query)

    suspend fun fetchCinemetaCatalogs(forceRefresh: Boolean = false): List<Catalog> {
        val cinemetaAddons = LocalSourcesStore.getAddons().filter {
            it.enabled && (
                it.id.equals("cinemeta", ignoreCase = true) ||
                    it.manifestUrl.contains("cinemeta", ignoreCase = true) ||
                    it.name.contains("cinemeta", ignoreCase = true)
                )
        }.ifEmpty {
            listOf(
                AddonConfig(
                    id = "cinemeta",
                    name = "Cinemeta",
                    manifestUrl = "https://v3-cinemeta.strem.io/manifest.json",
                    enabled = true,
                    builtin = true,
                )
            )
        }
        return client.fetchAddonHomeCatalogs(cinemetaAddons, forceRefresh = forceRefresh)
    }

    suspend fun searchCinemeta(query: String): List<Meta> =
        client.searchCinemeta(query)

    suspend fun fetchCinemetaMeta(type: String, id: String): Meta? =
        client.fetchCinemetaMeta(type, id)

    suspend fun fetchCinemetaMetaDirect(
        type: String,
        id: String,
        forceRefresh: Boolean = false,
    ): Meta? = client.fetchCinemetaMeta(type, id, forceRefresh = forceRefresh)

    suspend fun fetchRawStreams(type: String, streamId: String): List<Stream> =
        client.fetchRawStreamsFromAddons(LocalSourcesStore.getAddons(), type, streamId)

    suspend fun fetchRawStreamsWithStatus(
        type: String,
        streamId: String,
        onStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
        forceRefresh: Boolean = false,
        isPrefetch: Boolean = false,
        allowAdultAddons: Boolean = false,
        allowNonAdultAddons: Boolean = true,
    ): List<Stream> = client.fetchRawStreamsWithStatus(
        addons = LocalSourcesStore.getAddons(),
        type = type,
        streamId = streamId,
        onStatus = onStatus,
        onStreamsBatch = onStreamsBatch,
        forceRefresh = forceRefresh,
        isPrefetch = isPrefetch,
        allowAdultAddons = allowAdultAddons,
        allowNonAdultAddons = allowNonAdultAddons,
    )

    suspend fun fetchStreamsFromSingleAddon(
        addonId: String,
        type: String,
        streamId: String,
        onStatus: suspend (AddonScanStatus) -> Unit,
        onStreamsBatch: (suspend (List<Stream>) -> Unit)? = null,
    ): List<Stream> {
        val target = LocalSourcesStore.getAddons().filter { it.id == addonId && it.enabled }
        if (target.isEmpty()) return emptyList()
        return client.fetchRawStreamsWithStatus(target, type, streamId, onStatus, onStreamsBatch, forceRefresh = true)
    }

    suspend fun fetchPlayableStreams(type: String, streamId: String): List<PlayableStream> =
        client.fetchStreamsFromAddons(LocalSourcesStore.getAddons(), type, streamId)
}
