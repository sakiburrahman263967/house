package com.sakib.mymoviehouse.data.remote

import android.content.Context
import com.google.gson.JsonParser
import com.lagradost.cloudstream3.CloudstreamRuntimeRegistry
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.model.Video
import dalvik.system.DexClassLoader
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

data class LoadedCs3PluginInfo(
    val pluginKey: String,
    val name: String,
    val className: String,
    val filePath: String,
    val apiCount: Int,
    val error: String? = null,
)

/**
 * Native on-device `.cs3` CloudStream plugin loader & execution engine.
 * - Downloads `.cs3` ZIP binaries into app-private `filesDir/cloudstream_plugins`
 * - Parses `manifest.json` (`pluginClassName`) inside the `.cs3` archive
 * - Marks `.cs3` read-only for Android 14+ security compliance and loads via `DexClassLoader`
 * - Thread-safely instantiates `BasePlugin`, registers `MainAPI` providers, and runs
 *   `search` / `load` / `loadLinks` with strict per-plugin Throwable & timeout isolation.
 * - Prioritizes Redowan (BDIX/Ullu) -> re-3arabi / Kekik (Arabic/Turkish) -> Custom -> Phisher.
 */
object CloudstreamPluginLoader {

    private var appContext: Context? = null
    private val loadedApis = ConcurrentHashMap<String, List<MainAPI>>()
    private val pluginStatus = ConcurrentHashMap<String, LoadedCs3PluginInfo>()
    private val pluginPriority = ConcurrentHashMap<String, Int>()

    fun init(context: Context) {
        appContext = context.applicationContext
        CloudstreamWebViewExtractor.init(context.applicationContext)
    }

    fun isCs3Id(id: String): Boolean = id.startsWith("cs3:")

    fun encodeCs3Id(pluginKey: String, targetUrl: String): String {
        val encKey = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(pluginKey.toByteArray(StandardCharsets.UTF_8))
        val encUrl = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(targetUrl.toByteArray(StandardCharsets.UTF_8))
        return "cs3:$encKey:$encUrl"
    }

    fun decodeCs3Id(id: String): Pair<String, String>? {
        if (!id.startsWith("cs3:")) return null
        val rest = id.removePrefix("cs3:")
        val sep = rest.indexOf(':')
        if (sep <= 0 || sep >= rest.length - 1) return null
        return runCatching {
            val key = String(Base64.getUrlDecoder().decode(rest.substring(0, sep)), StandardCharsets.UTF_8)
            val url = String(Base64.getUrlDecoder().decode(rest.substring(sep + 1)), StandardCharsets.UTF_8)
            if (key.isBlank() || url.isBlank()) null else (key to url)
        }.getOrNull()
    }

    private fun pluginDir(): File? {
        val ctx = appContext ?: return null
        return File(ctx.filesDir, "cloudstream_plugins").apply { mkdirs() }
    }

    private fun dexCacheDir(): File? {
        val ctx = appContext ?: return null
        return ctx.getDir("cs3_dex_opt", Context.MODE_PRIVATE).apply { mkdirs() }
    }

    fun isPluginInstalled(pluginKey: String): Boolean {
        val dir = pluginDir() ?: return false
        val safeName = pluginKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(dir, "$safeName.cs3").exists()
    }

    fun getLoadedInfos(): List<LoadedCs3PluginInfo> = pluginStatus.values.toList()

    fun getLoadedPluginKeys(): Set<String> = loadedApis.keys.toSet()

    suspend fun downloadAndLoadPlugin(plugin: CloudStreamPlugin): LoadedCs3PluginInfo {
        val ctx = appContext ?: return LoadedCs3PluginInfo(
            pluginKey = plugin.pluginKey,
            name = plugin.name,
            className = "",
            filePath = "",
            apiCount = 0,
            error = "Application context not initialized",
        )
        val dir = pluginDir() ?: return LoadedCs3PluginInfo(
            pluginKey = plugin.pluginKey,
            name = plugin.name,
            className = "",
            filePath = "",
            apiCount = 0,
            error = "Plugin storage unavailable",
        )
        val safeName = plugin.pluginKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val targetFile = File(dir, "$safeName.cs3")

        val downloadUrl = plugin.url?.takeIf { it.startsWith("http", ignoreCase = true) }
        if ((!targetFile.exists() || targetFile.length() == 0L) && downloadUrl != null) {
            val bytes = HttpClients.downloadBytes(downloadUrl)
                ?: return LoadedCs3PluginInfo(
                    pluginKey = plugin.pluginKey,
                    name = plugin.name,
                    className = "",
                    filePath = targetFile.absolutePath,
                    apiCount = 0,
                    error = "Failed to download .cs3 from $downloadUrl",
                )
            if (bytes.isEmpty()) {
                return LoadedCs3PluginInfo(
                    pluginKey = plugin.pluginKey,
                    name = plugin.name,
                    className = "",
                    filePath = targetFile.absolutePath,
                    apiCount = 0,
                    error = "Empty .cs3 archive from $downloadUrl",
                )
            }
            if (targetFile.exists()) {
                targetFile.setWritable(true)
                targetFile.delete()
            }
            targetFile.writeBytes(bytes)
        }

        if (!targetFile.exists() || targetFile.length() == 0L) {
            return LoadedCs3PluginInfo(
                pluginKey = plugin.pluginKey,
                name = plugin.name,
                className = "",
                filePath = "",
                apiCount = 0,
                error = "No .cs3 URL provided for ${plugin.name}",
            )
        }

        val info = loadCs3File(ctx, plugin.pluginKey, plugin.name, targetFile)
        if (info.error != null && info.apiCount == 0 && targetFile.exists() && downloadUrl != null) {
            // Remove corrupt/unreadable archive so a later attempt can re-download cleanly.
            if (info.error.contains("zip", ignoreCase = true) ||
                info.error.contains("manifest.json", ignoreCase = true)
            ) {
                runCatching {
                    targetFile.setWritable(true)
                    targetFile.delete()
                }
            }
        }
        return info
    }

    fun loadCs3File(
        context: Context,
        pluginKey: String,
        pluginName: String,
        cs3File: File,
    ): LoadedCs3PluginInfo {
        return try {
            // Android 14+ requires dynamically loaded dex containers to be read-only
            cs3File.setReadOnly()
            val optDir = dexCacheDir() ?: context.getDir("cs3_dex_opt", Context.MODE_PRIVATE)

            val manifestJson = ZipFile(cs3File).use { zip ->
                val entry = zip.getEntry("manifest.json")
                    ?: return LoadedCs3PluginInfo(
                        pluginKey = pluginKey,
                        name = pluginName,
                        className = "",
                        filePath = cs3File.absolutePath,
                        apiCount = 0,
                        error = "Invalid .cs3 archive (missing manifest.json)",
                    )
                zip.getInputStream(entry).bufferedReader().use { it.readText() }
            }

            val obj = JsonParser.parseString(manifestJson).asJsonObject
            val pluginClassName = obj.get("pluginClassName")?.takeIf { !it.isJsonNull }?.asString
                ?: return LoadedCs3PluginInfo(
                    pluginKey = pluginKey,
                    name = pluginName,
                    className = "",
                    filePath = cs3File.absolutePath,
                    apiCount = 0,
                    error = "manifest.json missing pluginClassName",
                )

            val dexLoader = DexClassLoader(
                cs3File.absolutePath,
                optDir.absolutePath,
                null,
                context.classLoader,
            )

            // Synchronize around the shared CloudstreamRuntimeRegistry so concurrent plugin loads
            // never steal or clear another plugin's registered MainAPI instances.
            val apis: List<MainAPI> = synchronized(CloudstreamRuntimeRegistry) {
                CloudstreamRuntimeRegistry.clear()
                val clazz = dexLoader.loadClass(pluginClassName)
                val instance = clazz.getDeclaredConstructor().newInstance()
                if (instance is BasePlugin) {
                    instance.load()
                }
                val captured = CloudstreamRuntimeRegistry.registeredApis.toList()
                CloudstreamRuntimeRegistry.clear()
                captured
            }

            loadedApis[pluginKey] = apis
            val info = LoadedCs3PluginInfo(
                pluginKey = pluginKey,
                name = pluginName,
                className = pluginClassName,
                filePath = cs3File.absolutePath,
                apiCount = apis.size,
                error = if (apis.isEmpty()) "Plugin loaded but registered 0 MainAPI providers" else null,
            )
            pluginStatus[pluginKey] = info
            info
        } catch (t: Throwable) {
            val info = LoadedCs3PluginInfo(
                pluginKey = pluginKey,
                name = pluginName,
                className = "",
                filePath = cs3File.absolutePath,
                apiCount = 0,
                error = t.message ?: t::class.java.simpleName,
            )
            pluginStatus[pluginKey] = info
            info
        }
    }

    fun unloadPlugin(pluginKey: String) {
        loadedApis.remove(pluginKey)
        pluginStatus.remove(pluginKey)
        pluginPriority.remove(pluginKey)
        val dir = pluginDir() ?: return
        val safeName = pluginKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val file = File(dir, "$safeName.cs3")
        if (file.exists()) {
            file.setWritable(true)
            file.delete()
        }
    }

    suspend fun ensureEnabledPluginsLoaded(
        repos: List<CloudStreamRepo>,
        maxToLoad: Int = 16,
        titleHint: String? = null,
    ) = coroutineScope {
        val prioritizedRepos = LocalSourcesStore.prioritizeRepos(repos.filter { it.enabled })
        val priorityHints = titleHint?.lowercase().orEmpty()
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF\\u0980-\\u09FF ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }

        // Record repo priority rank for all enabled plugins (even already-loaded ones) so queries stay ordered.
        for (repo in prioritizedRepos) {
            val rank = LocalSourcesStore.repoPriorityRank(repo)
            for (plugin in repo.plugins) {
                pluginPriority[plugin.pluginKey] = minOf(pluginPriority[plugin.pluginKey] ?: rank, rank)
            }
        }

        // Balanced per-repo candidate selection so Redowan loads first, followed by re-3arabi, Kekik, custom, and Phisher.
        val picked = mutableListOf<CloudStreamPlugin>()
        val seenKeys = mutableSetOf<String>()

        fun scorePlugin(plugin: CloudStreamPlugin, rank: Int): Int {
            val hay = "${plugin.name} ${plugin.internalName} ${plugin.language} ${plugin.tvTypes.joinToString(" ")} ${plugin.description}".lowercase()
            var score = when (rank) {
                0 -> 100 // Redowan (BDIX / Ullu) first
                1 -> 75  // re-3arabi / Kekik (Arabic / Turkish)
                2 -> 60  // User-added repos
                else -> 35
            }
            if (hay.contains("ullu") || hay.contains("bdix") || hay.contains("dhaka") || hay.contains("roar") ||
                hay.contains("icc") || hay.contains("emw") || hay.contains("bangla") || hay.contains("hindi")
            ) {
                score += 18
            }
            if (hay.contains("arab") || hay.contains("3arabi") || hay.contains("turk") || hay.contains("dizi") ||
                hay.contains("kekik") || hay.contains("drama") || hay.contains("pakistan")
            ) {
                score += 14
            }
            priorityHints.forEach { tok -> if (hay.contains(tok)) score += 25 }
            return score
        }

        for (repo in prioritizedRepos) {
            if (picked.size >= maxToLoad) break
            val rank = LocalSourcesStore.repoPriorityRank(repo)
            val perRepoCap = when (rank) {
                0 -> 6
                1 -> 4
                2 -> 4
                else -> 3
            }
            val eligible = repo.plugins
                .filter { it.enabled && !it.url.isNullOrBlank() && !loadedApis.containsKey(it.pluginKey) && it.pluginKey !in seenKeys }
                .sortedByDescending { scorePlugin(it, rank) }
                .take(perRepoCap)
            for (p in eligible) {
                if (picked.size >= maxToLoad) break
                if (seenKeys.add(p.pluginKey)) {
                    picked.add(p)
                }
            }
        }

        // Fill remaining capacity if fewer than maxToLoad were selected across per-repo caps
        if (picked.size < maxToLoad) {
            for (repo in prioritizedRepos) {
                if (picked.size >= maxToLoad) break
                val rank = LocalSourcesStore.repoPriorityRank(repo)
                val extras = repo.plugins
                    .filter { it.enabled && !it.url.isNullOrBlank() && !loadedApis.containsKey(it.pluginKey) && it.pluginKey !in seenKeys }
                    .sortedByDescending { scorePlugin(it, rank) }
                for (p in extras) {
                    if (picked.size >= maxToLoad) break
                    if (seenKeys.add(p.pluginKey)) {
                        picked.add(p)
                    }
                }
            }
        }

        if (picked.isEmpty()) return@coroutineScope

        picked.map { plugin ->
            async {
                withTimeoutOrNull(7_000L) {
                    runCatching { downloadAndLoadPlugin(plugin) }
                }
            }
        }.awaitAll()
    }

    private fun orderedPluginApis(): List<Triple<String, Int, MainAPI>> {
        return loadedApis.entries
            .sortedBy { pluginPriority[it.key] ?: 3 }
            .flatMap { (pluginKey, apis) ->
                val rank = pluginPriority[pluginKey] ?: 3
                apis.map { api -> Triple(pluginKey, rank, api) }
            }
    }

    private fun pickBestSearchHit(hits: List<SearchResponse>, title: String): SearchResponse? {
        if (hits.isEmpty()) return null
        val cleanTitle = title.trim().lowercase()
        hits.firstOrNull { it.name.trim().equals(cleanTitle, ignoreCase = true) }?.let { return it }
        hits.firstOrNull { it.name.contains(cleanTitle, ignoreCase = true) }?.let { return it }
        val tokens = cleanTitle
            .replace(Regex("[^a-z0-9\\u0600-\\u06FF\\u0980-\\u09FF ]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
        if (tokens.isEmpty()) return hits.firstOrNull()
        return hits.maxByOrNull { hit ->
            val h = hit.name.lowercase()
            tokens.count { tok -> h.contains(tok) }
        }
    }

    suspend fun searchPluginsAsMeta(query: String, limit: Int = 18): List<Meta> = coroutineScope {
        val cleanQuery = query.trim()
        val ordered = orderedPluginApis()
        if (cleanQuery.isBlank() || ordered.isEmpty()) return@coroutineScope emptyList()

        val perApiHits = ordered.map { (pluginKey, rank, api) ->
            async {
                withTimeoutOrNull(7_000L) {
                    runCatching {
                        val hits = api.search(cleanQuery).orEmpty()
                        hits.take(6).mapNotNull { hit ->
                            val targetUrl = hit.url.trim()
                            if (targetUrl.isBlank() || hit.name.isBlank()) return@mapNotNull null
                            val isSeries = hit.type == TvType.TvSeries ||
                                hit.type == TvType.Anime ||
                                hit.type == TvType.AsianDrama ||
                                hit.type == TvType.Cartoon
                            rank to Meta(
                                id = encodeCs3Id(pluginKey, targetUrl),
                                type = if (isSeries) "series" else "movie",
                                name = hit.name,
                                poster = hit.posterUrl?.takeIf { it.isNotBlank() },
                                background = hit.posterUrl?.takeIf { it.isNotBlank() },
                                year = hit.year?.toString(),
                                releaseInfo = hit.year?.toString(),
                                addonId = "cloudstream-$pluginKey",
                                addonName = "[CloudStream] ${api.name}",
                            )
                        }
                    }.getOrDefault(emptyList())
                } ?: emptyList()
            }
        }.awaitAll().flatten()

        perApiHits
            .sortedBy { it.first }
            .map { it.second }
            .distinctBy { "${it.id}|${it.displayTitle}" }
            .take(limit)
    }

    suspend fun fetchMetaForCs3Id(id: String): Meta? = coroutineScope {
        val (pluginKey, targetUrl) = decodeCs3Id(id) ?: return@coroutineScope null
        val apis = loadedApis[pluginKey].orEmpty()
            .ifEmpty { loadedApis.values.flatten() }
        if (apis.isEmpty()) return@coroutineScope null

        for (api in apis) {
            val loaded = withTimeoutOrNull(10_000L) {
                runCatching { api.load(targetUrl) }.getOrNull()
            } ?: continue

            val isSeries = loaded is TvSeriesLoadResponse ||
                loaded.type == TvType.TvSeries ||
                loaded.type == TvType.Anime ||
                loaded.type == TvType.AsianDrama
            val poster = loaded.posterUrl?.takeIf { it.isNotBlank() }

            val videos = if (loaded is TvSeriesLoadResponse) {
                loaded.episodes.mapIndexed { idx, ep ->
                    val sNum = ep.season ?: 1
                    val eNum = ep.episode ?: (idx + 1)
                    val epTarget = ep.data.takeIf { it.isNotBlank() } ?: targetUrl
                    Video(
                        id = encodeCs3Id(pluginKey, epTarget),
                        season = sNum,
                        episode = eNum,
                        number = eNum,
                        title = ep.name?.takeIf { it.isNotBlank() } ?: "Episode $eNum",
                        name = ep.name?.takeIf { it.isNotBlank() } ?: "Episode $eNum",
                        overview = ep.description,
                        thumbnail = ep.posterUrl?.takeIf { it.isNotBlank() } ?: poster,
                    )
                }
            } else emptyList()

            val seasons = if (videos.isNotEmpty()) {
                videos.groupBy { it.season ?: 1 }.toSortedMap().map { (sNum, eps) ->
                    Season(
                        seasonNumber = sNum,
                        name = if (sNum == 0) "Specials" else "Season $sNum",
                        episodeCount = eps.size,
                        poster = poster,
                    )
                }
            } else emptyList()

            return@coroutineScope Meta(
                id = id,
                type = if (isSeries) "series" else "movie",
                name = loaded.name.ifBlank { api.name },
                poster = poster,
                background = poster,
                description = loaded.plot,
                year = loaded.year?.toString(),
                releaseInfo = loaded.year?.toString(),
                videos = videos,
                seasons = seasons,
                totalSeasons = seasons.size.takeIf { it > 0 },
                totalEpisodes = videos.size.takeIf { it > 0 },
                addonId = "cloudstream-$pluginKey",
                addonName = "[CloudStream] ${api.name}",
            )
        }
        null
    }

    suspend fun fetchStreamsForCs3Id(id: String): List<Stream> = coroutineScope {
        val (pluginKey, targetUrl) = decodeCs3Id(id) ?: return@coroutineScope emptyList()
        val apis = loadedApis[pluginKey].orEmpty()
            .ifEmpty { loadedApis.values.flatten() }
        if (apis.isEmpty()) return@coroutineScope emptyList()

        apis.map { api ->
            async {
                withTimeoutOrNull(12_000L) {
                    runCatching {
                        val links = mutableListOf<ExtractorLink>()
                        // First try loadLinks directly (works for episode data strings)
                        api.loadLinks(
                            data = targetUrl,
                            isCasting = false,
                            subtitleCallback = {},
                            callback = { link -> synchronized(links) { links.add(link) } },
                        )
                        // If targetUrl was a show/movie page URL, resolve dataUrl via api.load()
                        if (links.isEmpty()) {
                            val loaded = api.load(targetUrl)
                            val dataUrl = when (loaded) {
                                is MovieLoadResponse -> loaded.dataUrl.ifBlank { loaded.url }
                                is TvSeriesLoadResponse -> loaded.episodes.firstOrNull()?.data ?: loaded.url
                                else -> loaded?.url.orEmpty()
                            }
                            if (dataUrl.isNotBlank() && dataUrl != targetUrl) {
                                api.loadLinks(
                                    data = dataUrl,
                                    isCasting = false,
                                    subtitleCallback = {},
                                    callback = { link -> synchronized(links) { links.add(link) } },
                                )
                            }
                        }
                        mapExtractorLinks(api = api, titleLabel = api.name, links = links)
                    }.getOrDefault(emptyList())
                } ?: emptyList()
            }
        }.awaitAll().flatten()
    }

    suspend fun queryLoadedPlugins(
        title: String,
        isSeries: Boolean,
        season: Int,
        episode: Int,
    ): List<Stream> = coroutineScope {
        val ordered = orderedPluginApis()
        if (ordered.isEmpty() || title.isBlank()) return@coroutineScope emptyList()

        val perApiResults = ordered.map { (_, rank, api) ->
            async {
                withTimeoutOrNull(9_000L) {
                    runCatching {
                        val searchHits = api.search(title).orEmpty()
                        val best = pickBestSearchHit(searchHits, title)
                            ?: return@runCatching (rank to emptyList<Stream>())

                        val loaded = api.load(best.url)
                        val dataUrl = when (loaded) {
                            is MovieLoadResponse -> loaded.dataUrl.ifBlank { loaded.url }
                            is TvSeriesLoadResponse -> {
                                val targetSeason = season.coerceAtLeast(1)
                                val targetEp = episode.coerceAtLeast(1)
                                val ep = loaded.episodes.firstOrNull {
                                    (it.season ?: 1) == targetSeason && (it.episode ?: 1) == targetEp
                                } ?: loaded.episodes.firstOrNull {
                                    (it.episode ?: 1) == targetEp
                                } ?: loaded.episodes.getOrNull(targetEp - 1)
                                    ?: loaded.episodes.firstOrNull()
                                ep?.data ?: loaded.url
                            }
                            else -> loaded?.url ?: best.url
                        }

                        if (dataUrl.isBlank()) return@runCatching (rank to emptyList<Stream>())

                        val links = mutableListOf<ExtractorLink>()
                        api.loadLinks(
                            data = dataUrl,
                            isCasting = false,
                            subtitleCallback = {},
                            callback = { link -> synchronized(links) { links.add(link) } },
                        )

                        rank to mapExtractorLinks(api = api, titleLabel = best.name, links = links)
                    }.getOrDefault(rank to emptyList())
                } ?: (rank to emptyList())
            }
        }.awaitAll()

        perApiResults
            .sortedBy { it.first }
            .flatMap { it.second }
    }

    private fun mapExtractorLinks(
        api: MainAPI,
        titleLabel: String,
        links: List<ExtractorLink>,
    ): List<Stream> {
        return links
            .filter { it.url.startsWith("http", ignoreCase = true) }
            .map { link ->
                val headers = buildMap {
                    putAll(link.headers)
                    if (link.referer.isNotBlank()) put("Referer", link.referer)
                }
                Stream(
                    url = link.url,
                    rawUrl = link.url,
                    name = "[CloudStream .cs3] ${api.name} - ${link.name}",
                    title = "$titleLabel (${link.source.ifBlank { api.name }})",
                    quality = if (link.quality > 400) "${link.quality}p" else "HD",
                    size = "CS3 Plugin",
                    addonId = "cs3-${api.name.lowercase()}",
                    addonName = "CloudStream (.cs3)",
                    serverName = "${api.name} (.cs3)",
                    behaviorHints = BehaviorHints(
                        notWebReady = link.url.contains(".mkv", true),
                        proxyHeaders = if (headers.isNotEmpty()) ProxyHeaders(headers) else null,
                    ),
                )
            }
    }
}
