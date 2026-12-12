package com.sakib.mymoviehouse.data.remote

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.net.Uri
import android.provider.OpenableColumns
import com.google.gson.JsonParser
import com.lagradost.cloudstream3.CloudstreamRuntimeRegistry
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.CloudStreamPlugin
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.InstalledCs3PluginMeta
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Stream
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

data class LoadedCs3PluginInfo(
    val pluginKey: String,
    val name: String,
    val className: String,
    val filePath: String,
    val apiCount: Int,
    val version: Int = 0,
    val error: String? = null,
)

data class Cs3BatchResult(
    val succeeded: Int,
    val failed: Int,
    val names: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
)

/**
 * Native on-device `.cs3` CloudStream plugin loader & execution engine.
 * - Atomic `.tmp` downloads with jsDelivr CDN fallback and SHA-256 verification (`sha256-...`)
 * - Read-only compliance for Android 14+ `DexClassLoader`
 * - `Plugin.load(context)` + `requiresResources` (`AssetManager.addAssetPath`) support
 * - Per-plugin MainAPI/ExtractorApi isolation and clean `beforeUnload()` lifecycle
 * - Version tracking, outdated bulk updates, local `.cs3` import, and DEX/OAT cache clearing
 */
object CloudstreamPluginLoader {

    private var appContext: Context? = null
    private val pluginLoadLock = Any()
    private val loadedApis = ConcurrentHashMap<String, List<MainAPI>>()
    private val loadedExtractors = ConcurrentHashMap<String, List<ExtractorApi>>()
    private val loadedInstances = ConcurrentHashMap<String, BasePlugin>()
    private val pluginStatus = ConcurrentHashMap<String, LoadedCs3PluginInfo>()
    private val csClient = CloudStreamClient()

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

    private fun sanitizedFileName(pluginKey: String): String =
        pluginKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    fun targetPluginFile(pluginKey: String): File? {
        val dir = pluginDir() ?: return null
        return File(dir, "${sanitizedFileName(pluginKey)}.cs3")
    }

    fun isPluginInstalled(pluginKey: String): Boolean {
        val metaPath = LocalSourcesStore.getInstalledCs3Meta(pluginKey)?.filePath
        if (!metaPath.isNullOrBlank() && File(metaPath).exists()) return true
        return targetPluginFile(pluginKey)?.exists() == true
    }

    fun isPluginLoadedOrInstalled(plugin: CloudStreamPlugin): Boolean =
        loadedApis.containsKey(plugin.pluginKey) ||
            pluginStatus.containsKey(plugin.pluginKey) ||
            isPluginInstalled(plugin.pluginKey)

    fun getLoadedInfos(): List<LoadedCs3PluginInfo> = pluginStatus.values.toList()

    fun getLoadedPluginKeys(): Set<String> = loadedApis.keys.toSet()

    fun getInstalledVersions(): Map<String, Int> =
        LocalSourcesStore.getInstalledCs3MetaMap().mapValues { it.value.version }

    fun hasUpdate(plugin: CloudStreamPlugin): Boolean {
        val installedMeta = LocalSourcesStore.getInstalledCs3Meta(plugin.pluginKey) ?: return false
        val targetExists = (installedMeta.filePath.isNotBlank() && File(installedMeta.filePath).exists()) ||
            isPluginInstalled(plugin.pluginKey)
        if (!targetExists) return false
        if (plugin.version == -1) return true
        if (plugin.version > installedMeta.version) return true
        val expectedHash = normalizeSha256Hash(plugin.fileHash)
        val installedHash = normalizeSha256Hash(installedMeta.fileHash)
        return expectedHash != null && installedHash != null && expectedHash != installedHash
    }

    fun getOutdatedPluginKeys(repos: List<CloudStreamRepo>): Set<String> {
        return repos.asSequence()
            .filter { it.enabled }
            .flatMap { it.plugins.asSequence() }
            .filter { it.status != 0 && hasUpdate(it) }
            .map { it.pluginKey }
            .toSet()
    }

    fun normalizeSha256Hash(rawHash: String?): String? {
        val cleaned = rawHash?.trim()?.lowercase()?.removePrefix("sha256-")?.trim().orEmpty()
        return cleaned.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
    }

    fun sha256HexWithPrefix(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { fis ->
            val buffer = ByteArray(8192)
            var read = fis.read(buffer)
            while (read != -1) {
                digest.update(buffer, 0, read)
                read = fis.read(buffer)
            }
        }
        return "sha256-" + digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    fun doesFileHashMatch(expectedFileHash: String?, actualPrefixedHash: String): Boolean {
        val expected = normalizeSha256Hash(expectedFileHash) ?: return true
        val actual = normalizeSha256Hash(actualPrefixedHash) ?: return false
        return expected == actual
    }

    suspend fun downloadAndLoadPlugin(
        plugin: CloudStreamPlugin,
        forceUpdate: Boolean = false,
    ): LoadedCs3PluginInfo {
        val ctx = appContext ?: return LoadedCs3PluginInfo(
            pluginKey = plugin.pluginKey,
            name = plugin.name,
            className = "",
            filePath = "",
            apiCount = 0,
            version = plugin.version,
            error = "Application context not initialized",
        )
        val dir = pluginDir() ?: return LoadedCs3PluginInfo(
            pluginKey = plugin.pluginKey,
            name = plugin.name,
            className = "",
            filePath = "",
            apiCount = 0,
            version = plugin.version,
            error = "Plugin storage unavailable",
        )

        val meta = LocalSourcesStore.getInstalledCs3Meta(plugin.pluginKey)
        val localSavedFile = meta?.filePath?.takeIf { it.isNotBlank() }?.let { File(it) }
        val targetFile = if (meta?.isLocal == true && localSavedFile?.exists() == true) {
            localSavedFile
        } else {
            File(dir, "${sanitizedFileName(plugin.pluginKey)}.cs3")
        }

        val hashAlreadyValidOnDisk = !forceUpdate &&
            targetFile.exists() &&
            !plugin.fileHash.isNullOrBlank() &&
            runCatching { doesFileHashMatch(plugin.fileHash, sha256HexWithPrefix(targetFile)) }.getOrDefault(false)

        val shouldDownload = !hashAlreadyValidOnDisk &&
            (forceUpdate || !targetFile.exists() || hasUpdate(plugin)) &&
            !plugin.url.isNullOrBlank() &&
            plugin.url.startsWith("http", ignoreCase = true)

        if (shouldDownload) {
            val downloadUrl = plugin.url!!
            val candidates = csClient.buildDownloadCandidates(downloadUrl)
            var lastDownloadError: String? = null
            var downloadedSuccessfully = false

            for (candidateUrl in candidates) {
                val bytes = HttpClients.downloadBytes(candidateUrl)
                if (bytes == null || bytes.isEmpty()) {
                    lastDownloadError = "Failed to download .cs3 from $candidateUrl"
                    continue
                }
                val tempFile = File.createTempFile(sanitizedFileName(plugin.pluginKey), ".cs3.tmp", ctx.cacheDir)
                try {
                    tempFile.writeBytes(bytes)
                    if (!plugin.fileHash.isNullOrBlank()) {
                        val actualHash = sha256HexWithPrefix(tempFile)
                        if (!doesFileHashMatch(plugin.fileHash, actualHash)) {
                            lastDownloadError = "SHA-256 verification failed for ${plugin.name}"
                            continue
                        }
                    }
                    if (targetFile.exists()) {
                        targetFile.setWritable(true)
                    }
                    moveReplacing(tempFile, targetFile)
                    downloadedSuccessfully = true
                    break
                } catch (t: Throwable) {
                    lastDownloadError = t.message ?: "Failed storing ${plugin.name}"
                } finally {
                    if (tempFile.exists()) tempFile.delete()
                }
            }

            if (!downloadedSuccessfully && !targetFile.exists()) {
                return LoadedCs3PluginInfo(
                    pluginKey = plugin.pluginKey,
                    name = plugin.name,
                    className = "",
                    filePath = targetFile.absolutePath,
                    apiCount = 0,
                    version = plugin.version,
                    error = lastDownloadError ?: "Failed to download .cs3 from $downloadUrl",
                )
            }
        }

        if (!targetFile.exists()) {
            return LoadedCs3PluginInfo(
                pluginKey = plugin.pluginKey,
                name = plugin.name,
                className = "",
                filePath = "",
                apiCount = 0,
                version = plugin.version,
                error = "No .cs3 archive available for ${plugin.name}",
            )
        }

        return loadCs3File(
            context = ctx,
            pluginKey = plugin.pluginKey,
            pluginName = plugin.name,
            cs3File = targetFile,
            expectedVersion = plugin.version,
            expectedHash = plugin.fileHash,
            pluginUrl = plugin.url,
            isLocal = meta?.isLocal ?: false,
        )
    }

    private fun moveReplacing(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: Throwable) {
            source.copyTo(target, overwrite = true)
        }
    }

    @Suppress("DEPRECATION")
    private fun createPluginResources(context: Context, cs3File: File): Resources? {
        return runCatching {
            val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
            val addAssetPath = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
            addAssetPath.invoke(assets, cs3File.absolutePath)
            val baseRes = context.resources
            Resources(assets, baseRes.displayMetrics, baseRes.configuration)
        }.getOrNull()
    }

    fun loadCs3File(
        context: Context,
        pluginKey: String,
        pluginName: String,
        cs3File: File,
        expectedVersion: Int = 0,
        expectedHash: String? = null,
        pluginUrl: String? = null,
        isLocal: Boolean = false,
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
                        version = expectedVersion,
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
                    version = expectedVersion,
                    error = "manifest.json missing pluginClassName",
                )
            val manifestVersion = obj.get("version")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.let { runCatching { it.asInt }.getOrNull() }
            val requiresResources = obj.get("requiresResources")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.let { runCatching { it.asBoolean }.getOrDefault(false) } ?: false

            val dexLoader = DexClassLoader(
                cs3File.absolutePath,
                optDir.absolutePath,
                null,
                context.classLoader,
            )

            val clazz = dexLoader.loadClass(pluginClassName)
            val instance = clazz.getDeclaredConstructor().newInstance()

            val (apis, extractors) = synchronized(pluginLoadLock) {
                detachLoadedRegistrationsLocked(pluginKey)

                val apiStartIdx = CloudstreamRuntimeRegistry.registeredApis.size
                val extStartIdx = CloudstreamRuntimeRegistry.registeredExtractors.size

                if (instance is BasePlugin) {
                    instance.filename = cs3File.absolutePath
                    if (instance is Plugin && requiresResources) {
                        instance.resources = createPluginResources(context, cs3File)
                    }
                    if (instance is Plugin) {
                        instance.load(context)
                    } else {
                        instance.load(context)
                    }
                    loadedInstances[pluginKey] = instance
                }

                val capturedApis = if (CloudstreamRuntimeRegistry.registeredApis.size > apiStartIdx) {
                    CloudstreamRuntimeRegistry.registeredApis.subList(
                        apiStartIdx,
                        CloudstreamRuntimeRegistry.registeredApis.size,
                    ).toList()
                } else emptyList()

                val capturedExts = if (CloudstreamRuntimeRegistry.registeredExtractors.size > extStartIdx) {
                    CloudstreamRuntimeRegistry.registeredExtractors.subList(
                        extStartIdx,
                        CloudstreamRuntimeRegistry.registeredExtractors.size,
                    ).toList()
                } else emptyList()

                capturedApis to capturedExts
            }

            loadedApis[pluginKey] = apis
            if (extractors.isNotEmpty()) {
                loadedExtractors[pluginKey] = extractors
            }

            val resolvedVersion = manifestVersion?.takeIf { it > 0 } ?: expectedVersion
            val actualHash = expectedHash ?: runCatching { sha256HexWithPrefix(cs3File) }.getOrNull()
            LocalSourcesStore.saveInstalledCs3Meta(
                InstalledCs3PluginMeta(
                    pluginKey = pluginKey,
                    internalName = pluginKey,
                    name = pluginName,
                    version = resolvedVersion,
                    fileHash = actualHash,
                    filePath = cs3File.absolutePath,
                    url = pluginUrl,
                    updatedAt = System.currentTimeMillis(),
                    isLocal = isLocal,
                )
            )

            val info = LoadedCs3PluginInfo(
                pluginKey = pluginKey,
                name = pluginName,
                className = pluginClassName,
                filePath = cs3File.absolutePath,
                apiCount = apis.size,
                version = resolvedVersion,
                error = if (apis.isEmpty() && extractors.isEmpty()) {
                    "Plugin loaded but registered 0 MainAPI/Extractor providers"
                } else null,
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
                version = expectedVersion,
                error = t.message ?: t::class.java.simpleName,
            )
            pluginStatus[pluginKey] = info
            info
        }
    }

    private fun detachLoadedRegistrationsLocked(pluginKey: String) {
        loadedInstances.remove(pluginKey)?.let { instance ->
            runCatching { instance.beforeUnload() }
        }
        loadedApis.remove(pluginKey)?.let { oldApis ->
            if (oldApis.isNotEmpty()) {
                CloudstreamRuntimeRegistry.registeredApis.removeAll(oldApis.toSet())
            }
        }
        loadedExtractors.remove(pluginKey)?.let { oldExts ->
            if (oldExts.isNotEmpty()) {
                CloudstreamRuntimeRegistry.registeredExtractors.removeAll(oldExts.toSet())
            }
        }
    }

    fun unloadPlugin(pluginKey: String) {
        synchronized(pluginLoadLock) {
            detachLoadedRegistrationsLocked(pluginKey)
        }
        pluginStatus.remove(pluginKey)
        val meta = LocalSourcesStore.getInstalledCs3Meta(pluginKey)
        LocalSourcesStore.removeInstalledCs3Meta(pluginKey)
        val metaFile = meta?.filePath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (metaFile != null && metaFile.exists()) {
            metaFile.setWritable(true)
            metaFile.delete()
        }
        val file = targetPluginFile(pluginKey)
        if (file != null && file.exists()) {
            file.setWritable(true)
            file.delete()
        }
    }

    fun unloadPluginsForRepo(
        repo: CloudStreamRepo,
        remainingRepos: List<CloudStreamRepo> = LocalSourcesStore.getCloudStreamRepos(),
    ): Int {
        val activeOtherKeys = remainingRepos
            .asSequence()
            .filter { it.id != repo.id }
            .flatMap { it.plugins.asSequence() }
            .map { it.pluginKey }
            .toSet()

        var removed = 0
        for (plugin in repo.plugins) {
            if (plugin.pluginKey !in activeOtherKeys) {
                unloadPlugin(plugin.pluginKey)
                removed++
            }
        }
        return removed
    }

    suspend fun updateOutdatedPlugins(repos: List<CloudStreamRepo>): Cs3BatchResult = coroutineScope {
        val outdatedPlugins = repos
            .filter { it.enabled }
            .flatMap { it.plugins }
            .filter { it.status != 0 && !it.url.isNullOrBlank() && hasUpdate(it) }
            .distinctBy { it.pluginKey }

        if (outdatedPlugins.isEmpty()) {
            return@coroutineScope Cs3BatchResult(succeeded = 0, failed = 0)
        }

        val results = outdatedPlugins.map { plugin ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(12_000L) {
                    downloadAndLoadPlugin(plugin, forceUpdate = true)
                } ?: LoadedCs3PluginInfo(
                    pluginKey = plugin.pluginKey,
                    name = plugin.name,
                    className = "",
                    filePath = "",
                    apiCount = 0,
                    error = "Timed out updating ${plugin.name}",
                )
            }
        }.awaitAll()

        val okNames = results.filter { it.error == null }.map { it.name }
        val errs = results.mapNotNull { it.error }
        Cs3BatchResult(
            succeeded = okNames.size,
            failed = errs.size,
            names = okNames,
            errors = errs,
        )
    }

    suspend fun downloadMissingPluginsInRepo(
        repo: CloudStreamRepo,
        maxCount: Int = 25,
    ): Cs3BatchResult = coroutineScope {
        val missing = repo.plugins
            .filter { it.enabled && it.status != 0 && !it.url.isNullOrBlank() && !isPluginInstalled(it.pluginKey) }
            .take(maxCount)

        if (missing.isEmpty()) {
            return@coroutineScope Cs3BatchResult(succeeded = 0, failed = 0)
        }

        val results = missing.map { plugin ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(10_000L) {
                    downloadAndLoadPlugin(plugin, forceUpdate = false)
                } ?: LoadedCs3PluginInfo(
                    pluginKey = plugin.pluginKey,
                    name = plugin.name,
                    className = "",
                    filePath = "",
                    apiCount = 0,
                    error = "Timed out downloading ${plugin.name}",
                )
            }
        }.awaitAll()

        val okNames = results.filter { it.error == null }.map { it.name }
        val errs = results.mapNotNull { it.error }
        Cs3BatchResult(
            succeeded = okNames.size,
            failed = errs.size,
            names = okNames,
            errors = errs,
        )
    }

    suspend fun importLocalCs3(
        context: Context,
        uri: Uri,
    ): LoadedCs3PluginInfo = withContext(Dispatchers.IO) {
        init(context)
        val dir = pluginDir() ?: return@withContext LoadedCs3PluginInfo(
            pluginKey = "",
            name = "Local .cs3",
            className = "",
            filePath = "",
            apiCount = 0,
            error = "Plugin storage unavailable",
        )

        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "imported_${System.currentTimeMillis()}.cs3"

        val baseSlug = displayName
            .removeSuffix(".cs3")
            .removeSuffix(".zip")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "local_plugin_${System.currentTimeMillis()}" }

        val tempFile = File.createTempFile("import_${baseSlug}_", ".cs3.tmp", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext LoadedCs3PluginInfo(
                    pluginKey = baseSlug,
                    name = displayName,
                    className = "",
                    filePath = "",
                    apiCount = 0,
                    error = "Could not open selected .cs3 file.",
                )
            input.use { src ->
                tempFile.outputStream().use { dst ->
                    src.copyTo(dst)
                }
            }
            if (tempFile.length() < 64L) {
                return@withContext LoadedCs3PluginInfo(
                    pluginKey = baseSlug,
                    name = displayName,
                    className = "",
                    filePath = "",
                    apiCount = 0,
                    error = "Selected file is too small to be a valid .cs3 archive.",
                )
            }

            // Inspect manifest.json inside archive
            val manifestObj = ZipFile(tempFile).use { zip ->
                val entry = zip.getEntry("manifest.json")
                    ?: return@withContext LoadedCs3PluginInfo(
                        pluginKey = baseSlug,
                        name = displayName,
                        className = "",
                        filePath = "",
                        apiCount = 0,
                        error = "Invalid .cs3 file: missing manifest.json inside archive.",
                    )
                val raw = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                JsonParser.parseString(raw).asJsonObject
            }

            val pluginClassName = manifestObj.get("pluginClassName")?.takeIf { !it.isJsonNull }?.asString
                ?: return@withContext LoadedCs3PluginInfo(
                    pluginKey = baseSlug,
                    name = displayName,
                    className = "",
                    filePath = "",
                    apiCount = 0,
                    error = "manifest.json is missing pluginClassName.",
                )
            val internalName = manifestObj.get("internalName")?.takeIf { !it.isJsonNull }?.asString
                ?: baseSlug
            val pluginName = manifestObj.get("name")?.takeIf { !it.isJsonNull }?.asString
                ?: baseSlug
            val version = manifestObj.get("version")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                ?.let { runCatching { it.asInt }.getOrDefault(1) } ?: 1

            val pluginKey = "local_$internalName"
            val targetFile = File(dir, "${sanitizedFileName(pluginKey)}.cs3")
            if (targetFile.exists()) targetFile.setWritable(true)
            moveReplacing(tempFile, targetFile)

            val fileHash = runCatching { sha256HexWithPrefix(targetFile) }.getOrNull()
            val fileSize = targetFile.length()

            val info = loadCs3File(
                context = context,
                pluginKey = pluginKey,
                pluginName = pluginName,
                cs3File = targetFile,
                expectedVersion = version,
                expectedHash = fileHash,
                pluginUrl = null,
                isLocal = true,
            )

            LocalSourcesStore.upsertLocalImportedCs3Plugin(
                CloudStreamPlugin(
                    internalName = pluginKey,
                    name = pluginName,
                    url = null,
                    language = "local",
                    tvTypes = listOf("Movie", "TvSeries"),
                    enabled = true,
                    version = info.version.coerceAtLeast(version),
                    status = 1,
                    authors = listOf("Local Import"),
                    fileSize = fileSize,
                    fileHash = fileHash,
                    description = "Imported file: $displayName (${pluginClassName.substringAfterLast('.')})",
                )
            )

            info
        } catch (t: Throwable) {
            LoadedCs3PluginInfo(
                pluginKey = baseSlug,
                name = displayName,
                className = "",
                filePath = "",
                apiCount = 0,
                error = t.message ?: t::class.java.simpleName,
            )
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    fun clearAllOatAndDexCache(context: Context): Int {
        init(context)
        var removedCount = 0
        dexCacheDir()?.listFiles()?.forEach { child ->
            val ok = if (child.isDirectory) child.deleteRecursively() else child.delete()
            if (ok) removedCount++
        }
        pluginDir()?.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name.equals("oat", ignoreCase = true)) {
                if (child.deleteRecursively()) removedCount++
            } else if (child.isDirectory) {
                child.listFiles { sub -> sub.name.equals("oat", ignoreCase = true) && sub.isDirectory }
                    ?.forEach { oatDir ->
                        if (oatDir.deleteRecursively()) removedCount++
                    }
            }
        }
        return removedCount
    }

    suspend fun ensureEnabledPluginsLoaded(
        repos: List<CloudStreamRepo>,
        maxToLoad: Int = 8,
    ) = coroutineScope {
        val candidates = repos
            .filter { it.enabled }
            .sortedBy { if (it.builtin) 1 else 0 } // Prioritize user-added & local repos first
            .flatMap { it.plugins }
            .filter {
                it.enabled &&
                    it.status != 0 &&
                    (!it.url.isNullOrBlank() || isPluginInstalled(it.pluginKey)) &&
                    !loadedApis.containsKey(it.pluginKey)
            }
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

    suspend fun queryPluginCatalog(
        plugin: CloudStreamPlugin,
        type: String,
        page: Int,
        searchQuery: String,
    ): List<Meta> {
        val apis = loadedApis[plugin.pluginKey].orEmpty()
        if (apis.isEmpty()) return emptyList()
        val api = apis.firstOrNull() ?: return emptyList()
        val hits: List<SearchResponse> = withTimeoutOrNull(5_500L) {
            runCatching {
                if (searchQuery.isNotBlank()) {
                    api.search(searchQuery).orEmpty()
                } else if (api.hasMainPage) {
                    api.getMainPage(page.coerceAtLeast(1), MainPageRequest(name = plugin.name, data = api.mainUrl))
                        ?.items
                        ?.flatMap { it.list }
                        .orEmpty()
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())
        }.orEmpty()
        if (hits.isEmpty()) return emptyList()
        val fallbackType = if (type == "series" || type == "tv") "series" else "movie"
        return hits.mapNotNull { hit ->
            val cleanUrl = hit.url.trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val encoded = URLEncoder.encode(cleanUrl, StandardCharsets.UTF_8.name())
            val itemType = when (hit.type) {
                TvType.TvSeries, TvType.Anime, TvType.AsianDrama -> "series"
                TvType.Movie, TvType.AnimeMovie, TvType.Documentary -> "movie"
                else -> fallbackType
            }
            Meta(
                id = "cs3:${plugin.pluginKey}:$encoded",
                name = hit.name.ifBlank { plugin.name },
                title = hit.name.ifBlank { plugin.name },
                type = itemType,
                poster = hit.posterUrl,
                background = hit.posterUrl,
                year = hit.year?.toString(),
                href = cleanUrl,
                addonId = "cloudstream-${plugin.pluginKey}",
                addonName = "[CloudStream] ${plugin.name}",
                genres = listOf("CloudStream", plugin.name),
            ).withNormalizedFallbackFields()
        }.take(25)
    }

    fun isCs3Id(id: String): Boolean = id.startsWith("cs3:")

    private fun parseCs3Id(id: String): Pair<String, String>? {
        if (!id.startsWith("cs3:")) return null
        val rest = id.removePrefix("cs3:")
        val sep = rest.indexOf(':')
        if (sep <= 0) return null
        val pluginKey = rest.substring(0, sep)
        val encodedUrl = rest.substring(sep + 1)
        val itemUrl = runCatching {
            java.net.URLDecoder.decode(encodedUrl, StandardCharsets.UTF_8.name())
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return pluginKey to itemUrl
    }

    suspend fun loadMetaByCs3Id(id: String): Meta? {
        val (pluginKey, itemUrl) = parseCs3Id(id) ?: return null
        val api = loadedApis[pluginKey]?.firstOrNull() ?: return null
        val loaded = withTimeoutOrNull(8_000L) {
            runCatching { api.load(itemUrl) }.getOrNull()
        } ?: return null
        val isSeries = loaded is TvSeriesLoadResponse
        val videos = if (loaded is TvSeriesLoadResponse) {
            loaded.episodes.mapIndexed { idx, ep ->
                val s = ep.season ?: 1
                val e = ep.episode ?: (idx + 1)
                com.sakib.mymoviehouse.data.model.Video(
                    id = "$id:$s:$e",
                    title = ep.name ?: "Episode $e",
                    season = s,
                    episode = e,
                    number = e,
                    thumbnail = ep.posterUrl ?: loaded.posterUrl,
                    overview = ep.description,
                )
            }
        } else emptyList()
        val seasons = if (videos.isNotEmpty()) {
            videos.groupBy { it.season ?: 1 }.toSortedMap().map { (s, eps) ->
                com.sakib.mymoviehouse.data.model.Season(
                    seasonNumber = s,
                    name = "Season $s",
                    episodeCount = eps.size,
                )
            }
        } else emptyList()

        return Meta(
            id = id,
            name = loaded.name.ifBlank { api.name },
            title = loaded.name.ifBlank { api.name },
            type = if (isSeries) "series" else "movie",
            poster = loaded.posterUrl,
            background = loaded.posterUrl,
            description = loaded.plot,
            year = loaded.year?.toString(),
            href = itemUrl,
            addonId = "cloudstream-$pluginKey",
            addonName = "[CloudStream] ${api.name}",
            videos = videos,
            seasons = seasons,
            genres = listOf("CloudStream", api.name),
        ).withNormalizedFallbackFields()
    }

    suspend fun loadStreamsByCs3Id(id: String): List<Stream> {
        val parts = id.removePrefix("cs3:").split(":")
        val parsed = if (parts.size >= 4 && parts[parts.size - 1].toIntOrNull() != null && parts[parts.size - 2].toIntOrNull() != null) {
            val ep = parts.last().toInt()
            val season = parts[parts.size - 2].toInt()
            val baseId = "cs3:" + parts.dropLast(2).joinToString(":")
            Triple(baseId, season, ep)
        } else {
            Triple(id, 1, 1)
        }
        val (pluginKey, itemUrl) = parseCs3Id(parsed.first) ?: return emptyList()
        val api = loadedApis[pluginKey]?.firstOrNull() ?: return emptyList()
        val loaded = withTimeoutOrNull(8_000L) { runCatching { api.load(itemUrl) }.getOrNull() }
        val dataUrl = when (loaded) {
            is MovieLoadResponse -> loaded.dataUrl.ifBlank { loaded.url }
            is TvSeriesLoadResponse -> {
                val ep = loaded.episodes.firstOrNull {
                    (it.season ?: 1) == parsed.second && (it.episode ?: 1) == parsed.third
                } ?: loaded.episodes.getOrNull(parsed.third - 1)
                ep?.data ?: loaded.url
            }
            else -> loaded?.url ?: itemUrl
        }
        if (dataUrl.isBlank()) return emptyList()

        val links = mutableListOf<ExtractorLink>()
        withTimeoutOrNull(8_000L) {
            runCatching {
                api.loadLinks(
                    data = dataUrl,
                    isCasting = false,
                    subtitleCallback = {},
                    callback = { link -> synchronized(links) { links.add(link) } },
                )
            }
        }
        return links.filter { it.url.startsWith("http", ignoreCase = true) }.map { link ->
            val headers = buildMap {
                putAll(link.headers)
                if (link.referer.isNotBlank()) put("Referer", link.referer)
            }
            Stream(
                url = link.url,
                rawUrl = link.url,
                name = "[CloudStream .cs3] ${api.name} - ${link.name}",
                title = "${loaded?.name ?: api.name} (${link.source.ifBlank { api.name }})",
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
