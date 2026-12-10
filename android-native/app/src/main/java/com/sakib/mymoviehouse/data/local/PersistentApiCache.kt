package com.sakib.mymoviehouse.data.local

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.util.AppLogger
import java.io.File
import java.lang.reflect.Type
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Thread-safe two-tier (in-memory + JSON disk) cache for API responses, addon manifests,
 * Home catalogs, addon metadata/platforms/episodes, search results, and scanned stream resources.
 *
 * Designed so the first app launch warms the cache and subsequent launches / screen navigations
 * load instantaneously without re-querying dozens of remote APIs and addons from scratch.
 */
object PersistentApiCache {

    private const val CACHE_DIR_NAME = "mmh_api_cache_v1"
    private const val MAX_MEM_ENTRIES = 320

    private data class CacheEntry(
        val namespace: String,
        val keyHash: String,
        val savedAtMs: Long,
        val ttlMs: Long,
        val payloadJson: String,
    ) {
        fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
            ttlMs > 0L && (nowMs - savedAtMs) > ttlMs
    }

    data class CacheResult<T>(
        val value: T,
        val isExpired: Boolean,
        val savedAtMs: Long,
    )

    val gson = Gson()
    private val memory = ConcurrentHashMap<String, CacheEntry>()
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mmh-api-cache-io").apply { isDaemon = true }
    }

    @Volatile
    private var cacheDir: File? = null

    fun init(context: Context) {
        val dir = File(context.applicationContext.cacheDir, CACHE_DIR_NAME)
        initDir(dir)
    }

    internal fun initForTest(dir: File) {
        memory.clear()
        initDir(dir)
    }

    internal fun flushIoForTest() {
        runCatching { ioExecutor.submit {}.get() }
    }

    private fun initDir(dir: File) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            cacheDir = dir
            AppLogger.addon("PersistentApiCache initialized dir=${dir.name}")
        }
    }

    fun <T> get(
        namespace: String,
        key: String,
        clazz: Class<T>,
        allowStale: Boolean = false,
    ): CacheResult<T>? = getWithType(namespace, key, clazz, allowStale)

    inline fun <reified T> getTyped(
        namespace: String,
        key: String,
        allowStale: Boolean = false,
    ): CacheResult<T>? {
        val type = object : TypeToken<T>() {}.type
        return getWithType(namespace, key, type, allowStale)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> getWithType(
        namespace: String,
        key: String,
        type: Type,
        allowStale: Boolean = false,
    ): CacheResult<T>? {
        val composite = compositeKey(namespace, key)
        val entry = memory[composite] ?: readFromDisk(namespace, key, composite) ?: return null
        val expired = entry.isExpired()
        if (expired && !allowStale) return null

        val parsed = runCatching {
            gson.fromJson<T>(entry.payloadJson, type)
        }.getOrNull() ?: return null

        return CacheResult(
            value = parsed,
            isExpired = expired,
            savedAtMs = entry.savedAtMs,
        )
    }

    fun getRawJson(
        namespace: String,
        key: String,
        allowStale: Boolean = false,
    ): CacheResult<String>? {
        val composite = compositeKey(namespace, key)
        val entry = memory[composite] ?: readFromDisk(namespace, key, composite) ?: return null
        val expired = entry.isExpired()
        if (expired && !allowStale) return null
        return CacheResult(entry.payloadJson, expired, entry.savedAtMs)
    }

    fun <T> put(
        namespace: String,
        key: String,
        value: T,
        ttlMs: Long,
    ) {
        val json = runCatching { gson.toJson(value) }.getOrNull() ?: return
        putRawJson(namespace, key, json, ttlMs)
    }

    fun putRawJson(
        namespace: String,
        key: String,
        payloadJson: String,
        ttlMs: Long,
    ) {
        if (payloadJson.isBlank()) return
        val composite = compositeKey(namespace, key)
        val entry = CacheEntry(
            namespace = namespace,
            keyHash = sha256(key),
            savedAtMs = System.currentTimeMillis(),
            ttlMs = ttlMs,
            payloadJson = payloadJson,
        )
        if (memory.size >= MAX_MEM_ENTRIES) {
            pruneMemory()
        }
        memory[composite] = entry

        val dir = cacheDir ?: return
        ioExecutor.execute {
            if (memory[composite] === entry) {
                writeEntryToDisk(dir, namespace, key, entry)
            }
        }
    }

    fun invalidate(namespace: String, key: String) {
        val composite = compositeKey(namespace, key)
        memory.remove(composite)
        val dir = cacheDir ?: return
        runCatching { fileFor(dir, namespace, key).delete() }
        ioExecutor.execute {
            runCatching { fileFor(dir, namespace, key).delete() }
        }
    }

    fun invalidateNamespace(namespace: String) {
        val prefix = "$namespace|"
        memory.keys.filter { it.startsWith(prefix) }.forEach { memory.remove(it) }
        val dir = cacheDir ?: return
        runCatching {
            val nsDir = File(dir, sanitizeNamespace(namespace))
            if (nsDir.exists()) nsDir.deleteRecursively()
        }
        ioExecutor.execute {
            runCatching {
                val nsDir = File(dir, sanitizeNamespace(namespace))
                if (nsDir.exists()) nsDir.deleteRecursively()
            }
        }
    }

    fun clearAll() {
        memory.clear()
        val dir = cacheDir ?: return
        runCatching {
            dir.listFiles()?.forEach { child ->
                if (child.isDirectory) child.deleteRecursively() else child.delete()
            }
        }
        ioExecutor.execute {
            runCatching {
                dir.listFiles()?.forEach { child ->
                    if (child.isDirectory) child.deleteRecursively() else child.delete()
                }
            }
        }
        AppLogger.addon("PersistentApiCache cleared")
    }

    fun getCacheStats(): Pair<Int, Long> {
        val dir = cacheDir ?: return memory.size to 0L
        return runCatching {
            var count = 0
            var bytes = 0L
            dir.walkTopDown().forEach { f ->
                if (f.isFile && f.name.endsWith(".json")) {
                    count++
                    bytes += f.length()
                }
            }
            count to bytes
        }.getOrDefault(memory.size to 0L)
    }

    private fun pruneMemory() {
        val now = System.currentTimeMillis()
        val expiredKeys = memory.entries.filter { it.value.isExpired(now) }.map { it.key }
        expiredKeys.forEach { memory.remove(it) }
        if (memory.size >= MAX_MEM_ENTRIES) {
            val oldest = memory.entries.sortedBy { it.value.savedAtMs }.take(MAX_MEM_ENTRIES / 4)
            oldest.forEach { memory.remove(it.key) }
        }
    }

    private fun readFromDisk(namespace: String, key: String, composite: String): CacheEntry? {
        val dir = cacheDir ?: return null
        val file = fileFor(dir, namespace, key)
        if (!file.exists() || !file.isFile) return null
        val entry = runCatching {
            val raw = file.readText(Charsets.UTF_8)
            gson.fromJson(raw, CacheEntry::class.java)
        }.getOrNull() ?: return null
        if (entry.payloadJson.isBlank()) return null
        memory[composite] = entry
        return entry
    }

    private fun writeEntryToDisk(dir: File, namespace: String, key: String, entry: CacheEntry) {
        runCatching {
            val target = fileFor(dir, namespace, key)
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(gson.toJson(entry), Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun fileFor(dir: File, namespace: String, key: String): File {
        val nsDir = File(dir, sanitizeNamespace(namespace))
        return File(nsDir, "${sha256(key)}.json")
    }

    private fun compositeKey(namespace: String, key: String): String = "$namespace|$key"

    private fun sanitizeNamespace(namespace: String): String =
        namespace.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "default" }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
