package com.sakib.mymoviehouse.data.remote

import android.content.Context
import com.google.gson.JsonParser
import com.lagradost.cloudstream3.CloudstreamRuntimeRegistry
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Stream
import dalvik.system.DexClassLoader
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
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
 * - Instantiates `BasePlugin`, registers `MainAPI` providers, and runs `search` / `load` / `loadLinks`
 *   with strict per-plugin Throwable isolation.
 */
object CloudstreamPluginLoader {

    private var appContext: Context? = null
    private val loadedApis = ConcurrentHashMap<String, List<MainAPI>>()
    private val pluginStatus = ConcurrentHashMap<String, LoadedCs3PluginInfo>()

    fun init(context: Context) {
        appContext = context.applicationContext
        CloudstreamWebViewExtractor.init(context.applicationContext)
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
        if (!targetFile.exists() && downloadUrl != null) {
            val bytes = HttpClients.downloadBytes(downloadUrl)
                ?: return LoadedCs3PluginInfo(
                    pluginKey = plugin.pluginKey,
                    name = plugin.name,
                    className = "",
                    filePath = targetFile.absolutePath,
                    apiCount = 0,
                    error = "Failed to download .cs3 from $downloadUrl",
                )
            if (targetFile.exists()) {
                targetFile.setWritable(true)
                targetFile.delete()
            }
            targetFile.writeBytes(bytes)
        }

        if (!targetFile.exists()) {
            return LoadedCs3PluginInfo(
                pluginKey = plugin.pluginKey,
                name = plugin.name,
                className = "",
                filePath = "",
                apiCount = 0,
                error = "No .cs3 URL provided for ${plugin.name}",
            )
        }

        return loadCs3File(ctx, plugin.pluginKey, plugin.name, targetFile)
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

            CloudstreamRuntimeRegistry.clear()
            val clazz = dexLoader.loadClass(pluginClassName)
            val instance = clazz.getDeclaredConstructor().newInstance()
            if (instance is BasePlugin) {
                instance.load()
            }
            val apis = CloudstreamRuntimeRegistry.registeredApis.toList()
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
        val dir = pluginDir() ?: return
        val safeName = pluginKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val file = File(dir, "$safeName.cs3")
        if (file.exists()) {
            file.setWritable(true)
            file.delete()
        }
    }

    suspend fun ensureEnabledPluginsLoaded(
        repos: List<com.sakib.mymoviehouse.data.model.CloudStreamRepo>,
        maxToLoad: Int = 8,
    ) = coroutineScope {
        val candidates = repos
            .filter { it.enabled }
            .sortedBy { if (it.builtin) 1 else 0 } // Prioritize user-added repos first
            .flatMap { it.plugins }
            .filter { it.enabled && !it.url.isNullOrBlank() && !loadedApis.containsKey(it.pluginKey) }
            .distinctBy { it.pluginKey }
            .take(maxToLoad)
        if (candidates.isEmpty()) return@coroutineScope

        candidates.map { plugin ->
            async {
                withTimeoutOrNull(6_000L) {
                    runCatching { downloadAndLoadPlugin(plugin) }
                }
            }
        }.awaitAll()
    }

    suspend fun queryLoadedPlugins(
        title: String,
        isSeries: Boolean,
        season: Int,
        episode: Int,
    ): List<Stream> = coroutineScope {
        val apis = loadedApis.values.flatten()
        if (apis.isEmpty() || title.isBlank()) return@coroutineScope emptyList()

        apis.map { api ->
            async {
                withTimeoutOrNull(8_000L) {
                    runCatching {
                        val searchHits = api.search(title).orEmpty()
                        val best = searchHits.firstOrNull { hit ->
                            hit.name.contains(title, ignoreCase = true)
                        } ?: searchHits.firstOrNull() ?: return@runCatching emptyList<Stream>()

                        val loaded = api.load(best.url)
                        val dataUrl = when (loaded) {
                            is MovieLoadResponse -> loaded.dataUrl.ifBlank { loaded.url }
                            is TvSeriesLoadResponse -> {
                                val ep = loaded.episodes.firstOrNull {
                                    (it.season ?: 1) == season && (it.episode ?: 1) == episode
                                } ?: loaded.episodes.getOrNull(episode - 1)
                                ep?.data ?: loaded.url
                            }
                            else -> loaded?.url ?: best.url
                        }

                        if (dataUrl.isBlank()) return@runCatching emptyList<Stream>()

                        val links = mutableListOf<ExtractorLink>()
                        api.loadLinks(
                            data = dataUrl,
                            isCasting = false,
                            subtitleCallback = {},
                            callback = { link -> synchronized(links) { links.add(link) } },
                        )

                        links.filter { it.url.startsWith("http", ignoreCase = true) }.map { link ->
                            val headers = buildMap {
                                putAll(link.headers)
                                if (link.referer.isNotBlank()) put("Referer", link.referer)
                            }
                            Stream(
                                url = link.url,
                                rawUrl = link.url,
                                name = "[CloudStream .cs3] ${api.name} - ${link.name}",
                                title = "${best.name} (${link.source.ifBlank { api.name }})",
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
                    }.getOrDefault(emptyList())
                } ?: emptyList()
            }
        }.awaitAll().flatten()
    }

    suspend fun fetchEpisodesForTitle(
        title: String,
        seasonNumber: Int,
        fallbackBaseId: String,
    ): List<com.sakib.mymoviehouse.data.model.Episode> = coroutineScope {
        val apis = loadedApis.values.flatten()
        if (apis.isEmpty() || title.isBlank()) return@coroutineScope emptyList()

        val candidates = apis.map { api ->
            async {
                withTimeoutOrNull(5_500L) {
                    runCatching {
                        val searchHits = api.search(title).orEmpty()
                        val best = searchHits.firstOrNull { hit ->
                            hit.name.equals(title, ignoreCase = true)
                        } ?: searchHits.firstOrNull { hit ->
                            hit.name.contains(title, ignoreCase = true)
                        } ?: return@runCatching emptyList<com.sakib.mymoviehouse.data.model.Episode>()

                        val loaded = api.load(best.url) as? TvSeriesLoadResponse
                            ?: return@runCatching emptyList<com.sakib.mymoviehouse.data.model.Episode>()
                        loaded.episodes
                            .filter { (it.season ?: 1) == seasonNumber }
                            .mapIndexed { idx, ep ->
                                val epNum = ep.episode ?: (idx + 1)
                                com.sakib.mymoviehouse.data.model.Episode(
                                    id = ep.data.takeIf { it.isNotBlank() } ?: "$fallbackBaseId:$seasonNumber:$epNum",
                                    episodeNumber = epNum,
                                    seasonNumber = ep.season ?: seasonNumber,
                                    name = ep.name?.takeIf { it.isNotBlank() } ?: "Episode $epNum",
                                    overview = ep.description.orEmpty(),
                                    stillPath = ep.posterUrl ?: loaded.posterUrl,
                                    airDate = "",
                                )
                            }
                            .distinctBy { it.episodeNumber }
                            .sortedBy { it.episodeNumber }
                    }.getOrDefault(emptyList())
                }.orEmpty()
            }
        }.awaitAll()
        candidates.firstOrNull { it.isNotEmpty() }.orEmpty()
    }
}
