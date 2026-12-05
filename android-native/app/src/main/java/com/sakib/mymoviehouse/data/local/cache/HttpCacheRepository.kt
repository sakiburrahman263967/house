package com.sakib.mymoviehouse.data.local.cache

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.reflect.Type
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Stale-while-revalidate persistent HTTP/API cache engine backed by Room `http_cache`.
 *
 * Security & safety invariants:
 * - Cache keys stored in DB/RAM are strictly SHA-256 hashes (never plaintext URLs or tokens).
 * - Error responses are never cached.
 * - Empty `streams` or `metas` results are capped at 2 minutes fresh TTL (and never stale-served beyond 2 minutes).
 * - Requests carrying user auth tokens (`Authorization`, `X-Emby-Token`, `Cookie`, etc.) are never persisted to shared cache.
 * - Enforces configurable byte cap (default 150 MB) via LRU (`lastAccessedAt`, `fetchedAt`) eviction.
 */
class HttpCacheEngine(
    @Volatile var backend: HttpCacheBackend = InMemoryHttpCacheBackend(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxSizeBytesProvider: () -> Long = { PrefsStore.getCacheMaxBytes() },
    private val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    data class FetchTtl(
        val freshMs: Long,
        val staleMs: Long = 0L,
    )

    data class RawFetchPayload(
        val body: String,
        val etag: String? = null,
        val isEmptyPayload: Boolean = false,
        val notModified: Boolean = false,
        val hasAuthHeader: Boolean = false,
        val freshTtlOverrideMs: Long? = null,
    )

    data class FetchResult<T>(
        val value: T,
        val status: CacheFetchStatus,
        val isStale: Boolean,
        val fetchedAt: Long,
        val etag: String? = null,
    )

    data class CacheKindStat(
        val kind: CacheKind,
        val entries: Int,
        val bytes: Long,
    )

    data class CacheStatsSnapshot(
        val totalBytes: Long = 0L,
        val maxBytes: Long = DEFAULT_MAX_CACHE_BYTES,
        val totalEntries: Int = 0,
        val hitsFresh: Long = 0L,
        val hitsStale: Long = 0L,
        val misses: Long = 0L,
        val refreshes: Long = 0L,
        val fails: Long = 0L,
        val hitRatePercent: Double = 0.0,
        val byKind: List<CacheKindStat> = emptyList(),
    )

    val gson = Gson()
    private val writeMutex = Mutex()
    private val inFlightMisses = ConcurrentHashMap<String, Deferred<RawFetchPayload?>>()
    private val inFlightRefreshes = ConcurrentHashMap<String, Boolean>()

    private val hitsFreshCount = AtomicLong(0L)
    private val hitsStaleCount = AtomicLong(0L)
    private val missesCount = AtomicLong(0L)
    private val refreshesCount = AtomicLong(0L)
    private val failsCount = AtomicLong(0L)

    /**
     * Canonical `cachedFetch` returning [FetchResult] using stale-while-revalidate:
     * 1. Fresh hit (`now <= expiresAt`): returns immediately without hitting network.
     * 2. Stale hit (`expiresAt < now <= staleUntil`): returns cached value immediately AND launches
     *    background refresh updating cache and invoking [onRefreshed] when newer data arrives.
     * 3. Miss (`entry == null || now > staleUntil` or `forceRefresh`): fetches with timeout, stores, returns.
     * 4. Network failure with ANY cached copy: returns cached copy (marked OFFLINE_STALE), never blank error.
     */
    suspend fun <T> cachedFetch(
        key: String,
        kind: CacheKind,
        ttl: FetchTtl,
        addonId: String? = null,
        forceRefresh: Boolean = false,
        timeoutMs: Long = DEFAULT_FETCH_TIMEOUT_MS,
        alwaysRevalidateOnHit: Boolean = false,
        parser: (String) -> T?,
        onRefreshed: (suspend (T) -> Unit)? = null,
        fetcher: suspend (existingEtag: String?) -> RawFetchPayload?,
    ): FetchResult<T>? {
        val started = clockMs()
        val keyHash = sha256Key("${kind.name}|$key")
        val existing = runCatching { backend.getByKey(keyHash) }.getOrNull()
        val now = clockMs()

        if (!forceRefresh && existing != null) {
            val parsedExisting = runCatching { parser(existing.body) }.getOrNull()
            if (parsedExisting != null) {
                if (now <= existing.expiresAt) {
                    hitsFreshCount.incrementAndGet()
                    runCatching { backend.touch(keyHash, now) }
                    val ms = (clockMs() - started).coerceAtLeast(0L)
                    logCache(kind, addonId, CacheFetchStatus.HIT_FRESH, ms)
                    if (alwaysRevalidateOnHit) {
                        scheduleBackgroundRefresh(
                            keyHash = keyHash,
                            kind = kind,
                            ttl = ttl,
                            addonId = addonId,
                            existing = existing,
                            timeoutMs = timeoutMs,
                            parser = parser,
                            onRefreshed = onRefreshed,
                            fetcher = fetcher,
                        )
                    }
                    return FetchResult(
                        value = parsedExisting,
                        status = CacheFetchStatus.HIT_FRESH,
                        isStale = false,
                        fetchedAt = existing.fetchedAt,
                        etag = existing.etag,
                    )
                }

                if (now <= existing.staleUntil) {
                    hitsStaleCount.incrementAndGet()
                    runCatching { backend.touch(keyHash, now) }
                    val ms = (clockMs() - started).coerceAtLeast(0L)
                    logCache(kind, addonId, CacheFetchStatus.HIT_STALE, ms)
                    scheduleBackgroundRefresh(
                        keyHash = keyHash,
                        kind = kind,
                        ttl = ttl,
                        addonId = addonId,
                        existing = existing,
                        timeoutMs = timeoutMs,
                        parser = parser,
                        onRefreshed = onRefreshed,
                        fetcher = fetcher,
                    )
                    return FetchResult(
                        value = parsedExisting,
                        status = CacheFetchStatus.HIT_STALE,
                        isStale = true,
                        fetchedAt = existing.fetchedAt,
                        etag = existing.etag,
                    )
                }
            }
        }

        // Miss (or past staleUntil, or forceRefresh)
        missesCount.incrementAndGet()
        val payload = try {
            deduplicatedFetch(keyHash, timeoutMs) {
                fetcher(existing?.etag)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }

        if (payload != null) {
            if (payload.notModified && existing != null) {
                val refreshedNow = clockMs()
                val effectiveFresh = (payload.freshTtlOverrideMs ?: ttl.freshMs).coerceAtLeast(1_000L)
                val newExpiresAt = refreshedNow + effectiveFresh
                val newStaleUntil = refreshedNow + effectiveFresh + ttl.staleMs.coerceAtLeast(0L)
                runCatching { backend.refreshTtl(keyHash, refreshedNow, newExpiresAt, newStaleUntil) }
                val existingParsed = runCatching { parser(existing.body) }.getOrNull()
                if (existingParsed != null) {
                    val ms = (clockMs() - started).coerceAtLeast(0L)
                    logCache(kind, addonId, CacheFetchStatus.REFRESH, ms)
                    return FetchResult(
                        value = existingParsed,
                        status = CacheFetchStatus.REFRESH,
                        isStale = false,
                        fetchedAt = refreshedNow,
                        etag = payload.etag ?: existing.etag,
                    )
                }
            }

            if (payload.body.isNotBlank()) {
                val parsed = runCatching { parser(payload.body) }.getOrNull()
                if (parsed != null) {
                    if (!payload.hasAuthHeader) {
                        storeEntry(
                            keyHash = keyHash,
                            body = payload.body,
                            etag = payload.etag,
                            kind = kind,
                            addonId = addonId,
                            ttl = ttl,
                            isEmptyPayload = payload.isEmptyPayload,
                            freshTtlOverrideMs = payload.freshTtlOverrideMs,
                        )
                    }
                    val ms = (clockMs() - started).coerceAtLeast(0L)
                    logCache(kind, addonId, CacheFetchStatus.MISS, ms)
                    return FetchResult(
                        value = parsed,
                        status = CacheFetchStatus.MISS,
                        isStale = false,
                        fetchedAt = clockMs(),
                        etag = payload.etag,
                    )
                }
            }
        }

        // Network failure or parse failure — fall back to ANY existing cached copy (offline/stale)
        if (existing != null) {
            val staleFallback = runCatching { parser(existing.body) }.getOrNull()
            if (staleFallback != null) {
                failsCount.incrementAndGet()
                val ms = (clockMs() - started).coerceAtLeast(0L)
                logCache(kind, addonId, CacheFetchStatus.OFFLINE_STALE, ms, extra = "offline/stale")
                return FetchResult(
                    value = staleFallback,
                    status = CacheFetchStatus.OFFLINE_STALE,
                    isStale = true,
                    fetchedAt = existing.fetchedAt,
                    etag = existing.etag,
                )
            }
        }

        failsCount.incrementAndGet()
        val ms = (clockMs() - started).coerceAtLeast(0L)
        logCache(kind, addonId, CacheFetchStatus.FAIL, ms)
        return null
    }

    suspend fun <T> cachedFetchJson(
        key: String,
        kind: CacheKind,
        ttl: FetchTtl,
        type: Type,
        addonId: String? = null,
        forceRefresh: Boolean = false,
        timeoutMs: Long = DEFAULT_FETCH_TIMEOUT_MS,
        alwaysRevalidateOnHit: Boolean = false,
        onRefreshed: (suspend (T) -> Unit)? = null,
        fetcher: suspend (existingEtag: String?) -> RawFetchPayload?,
    ): FetchResult<T>? {
        return cachedFetch(
            key = key,
            kind = kind,
            ttl = ttl,
            addonId = addonId,
            forceRefresh = forceRefresh,
            timeoutMs = timeoutMs,
            alwaysRevalidateOnHit = alwaysRevalidateOnHit,
            parser = { body -> runCatching { gson.fromJson<T>(body, type) }.getOrNull() },
            onRefreshed = onRefreshed,
            fetcher = fetcher,
        )
    }

    suspend inline fun <reified T> cachedFetchTyped(
        key: String,
        kind: CacheKind,
        ttl: FetchTtl,
        addonId: String? = null,
        forceRefresh: Boolean = false,
        timeoutMs: Long = DEFAULT_FETCH_TIMEOUT_MS,
        alwaysRevalidateOnHit: Boolean = false,
        noinline onRefreshed: (suspend (T) -> Unit)? = null,
        noinline fetcher: suspend (existingEtag: String?) -> RawFetchPayload?,
    ): FetchResult<T>? {
        val type = object : TypeToken<T>() {}.type
        return cachedFetchJson(
            key = key,
            kind = kind,
            ttl = ttl,
            type = type,
            addonId = addonId,
            forceRefresh = forceRefresh,
            timeoutMs = timeoutMs,
            alwaysRevalidateOnHit = alwaysRevalidateOnHit,
            onRefreshed = onRefreshed,
            fetcher = fetcher,
        )
    }

    /**
     * Direct write helper for repository-computed merged objects (e.g. merged series Meta).
     */
    suspend fun <T> putCachedObject(
        key: String,
        kind: CacheKind,
        value: T,
        ttl: FetchTtl,
        addonId: String? = null,
        etag: String? = null,
        isEmptyPayload: Boolean = false,
    ) {
        val json = runCatching { gson.toJson(value) }.getOrNull() ?: return
        if (json.isBlank()) return
        val keyHash = sha256Key("${kind.name}|$key")
        storeEntry(
            keyHash = keyHash,
            body = json,
            etag = etag,
            kind = kind,
            addonId = addonId,
            ttl = ttl,
            isEmptyPayload = isEmptyPayload,
            freshTtlOverrideMs = null,
        )
    }

    /**
     * Direct read helper for pre-warm checks or merged repository records.
     */
    suspend fun <T> getCachedObject(
        key: String,
        kind: CacheKind,
        type: Type,
        allowStale: Boolean = true,
        allowExpiredOffline: Boolean = false,
        addonId: String? = null,
    ): FetchResult<T>? {
        val started = clockMs()
        val keyHash = sha256Key("${kind.name}|$key")
        val existing = runCatching { backend.getByKey(keyHash) }.getOrNull() ?: return null
        val now = clockMs()
        val parsed = runCatching { gson.fromJson<T>(existing.body, type) }.getOrNull() ?: return null
        val isFresh = now <= existing.expiresAt
        val isWithinStale = now <= existing.staleUntil
        if (!isFresh && !(allowStale && isWithinStale) && !allowExpiredOffline) {
            return null
        }
        runCatching { backend.touch(keyHash, now) }
        val status = when {
            isFresh -> {
                hitsFreshCount.incrementAndGet()
                CacheFetchStatus.HIT_FRESH
            }
            isWithinStale -> {
                hitsStaleCount.incrementAndGet()
                CacheFetchStatus.HIT_STALE
            }
            else -> CacheFetchStatus.OFFLINE_STALE
        }
        logCache(kind, addonId ?: existing.addonId, status, (clockMs() - started).coerceAtLeast(0L))
        return FetchResult(
            value = parsed,
            status = status,
            isStale = !isFresh,
            fetchedAt = existing.fetchedAt,
            etag = existing.etag,
        )
    }

    suspend fun invalidateKey(key: String, kind: CacheKind) {
        val keyHash = sha256Key("${kind.name}|$key")
        runCatching { backend.deleteByKey(keyHash) }
    }

    suspend fun invalidateKind(kind: CacheKind) {
        runCatching { backend.deleteByKind(kind) }
    }

    suspend fun invalidateAddon(addonId: String) {
        if (addonId.isNotBlank()) {
            runCatching { backend.deleteByAddonId(addonId) }
        }
    }

    suspend fun clearAll() {
        runCatching { backend.clearAll() }
        hitsFreshCount.set(0L)
        hitsStaleCount.set(0L)
        missesCount.set(0L)
        refreshesCount.set(0L)
        failsCount.set(0L)
        AppLogger.cache("CLEAR_ALL http_cache cleared")
    }

    fun resetSessionCounters() {
        hitsFreshCount.set(0L)
        hitsStaleCount.set(0L)
        missesCount.set(0L)
        refreshesCount.set(0L)
        failsCount.set(0L)
    }

    suspend fun getStatsSnapshot(): CacheStatsSnapshot {
        val totalBytes = runCatching { backend.totalSizeBytes() }.getOrDefault(0L)
        val totalEntries = runCatching { backend.totalCount() }.getOrDefault(0)
        val rawByKind = runCatching { backend.statsByKind() }.getOrDefault(emptyList())
        val mappedByKind = CacheKind.entries.map { kind ->
            val found = rawByKind.firstOrNull { it.kind == kind.name }
            CacheKindStat(
                kind = kind,
                entries = found?.entryCount ?: 0,
                bytes = found?.totalBytes ?: 0L,
            )
        }
        val fresh = hitsFreshCount.get()
        val stale = hitsStaleCount.get()
        val miss = missesCount.get()
        val totalLookups = fresh + stale + miss
        val hitRate = if (totalLookups > 0L) ((fresh + stale).toDouble() / totalLookups.toDouble()) * 100.0 else 0.0
        return CacheStatsSnapshot(
            totalBytes = totalBytes,
            maxBytes = maxSizeBytesProvider(),
            totalEntries = totalEntries,
            hitsFresh = fresh,
            hitsStale = stale,
            misses = miss,
            refreshes = refreshesCount.get(),
            fails = failsCount.get(),
            hitRatePercent = hitRate,
            byKind = mappedByKind,
        )
    }

    private fun <T> scheduleBackgroundRefresh(
        keyHash: String,
        kind: CacheKind,
        ttl: FetchTtl,
        addonId: String?,
        existing: HttpCacheEntity,
        timeoutMs: Long,
        parser: (String) -> T?,
        onRefreshed: (suspend (T) -> Unit)?,
        fetcher: suspend (existingEtag: String?) -> RawFetchPayload?,
    ) {
        if (inFlightRefreshes.putIfAbsent(keyHash, true) != null) return
        backgroundScope.async {
            val start = clockMs()
            try {
                val payload = withTimeoutOrNull(timeoutMs) { fetcher(existing.etag) }
                if (payload == null) {
                    failsCount.incrementAndGet()
                    logCache(kind, addonId, CacheFetchStatus.FAIL, (clockMs() - start).coerceAtLeast(0L), extra = "bg_refresh")
                    return@async
                }
                if (payload.notModified) {
                    val now = clockMs()
                    val freshMs = (payload.freshTtlOverrideMs ?: ttl.freshMs).coerceAtLeast(1_000L)
                    backend.refreshTtl(keyHash, now, now + freshMs, now + freshMs + ttl.staleMs.coerceAtLeast(0L))
                    refreshesCount.incrementAndGet()
                    logCache(kind, addonId, CacheFetchStatus.REFRESH, (clockMs() - start).coerceAtLeast(0L), extra = "304")
                    return@async
                }
                if (payload.body.isNotBlank()) {
                    val parsed = runCatching { parser(payload.body) }.getOrNull()
                    if (parsed != null) {
                        if (!payload.hasAuthHeader) {
                            storeEntry(
                                keyHash = keyHash,
                                body = payload.body,
                                etag = payload.etag,
                                kind = kind,
                                addonId = addonId,
                                ttl = ttl,
                                isEmptyPayload = payload.isEmptyPayload,
                                freshTtlOverrideMs = payload.freshTtlOverrideMs,
                            )
                        }
                        refreshesCount.incrementAndGet()
                        logCache(kind, addonId, CacheFetchStatus.REFRESH, (clockMs() - start).coerceAtLeast(0L))
                        if (onRefreshed != null && payload.body != existing.body) {
                            runCatching { onRefreshed(parsed) }
                        }
                    }
                }
            } catch (_: Exception) {
                failsCount.incrementAndGet()
                logCache(kind, addonId, CacheFetchStatus.FAIL, (clockMs() - start).coerceAtLeast(0L), extra = "bg_refresh")
            } finally {
                inFlightRefreshes.remove(keyHash)
            }
        }
    }

    private suspend fun deduplicatedFetch(
        keyHash: String,
        timeoutMs: Long,
        block: suspend () -> RawFetchPayload?,
    ): RawFetchPayload? {
        while (true) {
            val existing = inFlightMisses[keyHash]
            if (existing != null && existing.isActive) {
                return existing.await()
            }
            var self: Deferred<RawFetchPayload?>? = null
            val deferred = backgroundScope.async(start = CoroutineStart.LAZY) {
                try {
                    withTimeoutOrNull(timeoutMs) { block() }
                } finally {
                    self?.let { inFlightMisses.remove(keyHash, it) }
                }
            }
            self = deferred
            val prev = inFlightMisses.putIfAbsent(keyHash, deferred)
            if (prev != null) {
                deferred.cancel()
                if (!prev.isCancelled) {
                    return prev.await()
                }
                inFlightMisses.remove(keyHash, prev)
                continue
            }
            deferred.start()
            return deferred.await()
        }
    }

    private suspend fun storeEntry(
        keyHash: String,
        body: String,
        etag: String?,
        kind: CacheKind,
        addonId: String?,
        ttl: FetchTtl,
        isEmptyPayload: Boolean,
        freshTtlOverrideMs: Long?,
    ) {
        val now = clockMs()
        val rawFresh = (freshTtlOverrideMs ?: ttl.freshMs).coerceAtLeast(1_000L)
        val rawStale = ttl.staleMs.coerceAtLeast(0L)
        // Safety Rule 9: empty streams/metas list capped at 2 minutes max
        val effectiveFresh = if (isEmptyPayload) minOf(rawFresh, EMPTY_RESULT_MAX_TTL_MS) else rawFresh
        val effectiveStale = if (isEmptyPayload) 0L else rawStale
        val sizeBytes = body.toByteArray(Charsets.UTF_8).size.toLong()
        val maxBytes = maxSizeBytesProvider().coerceAtLeast(1024L)
        if (sizeBytes > maxBytes) {
            // Do not store a single blob larger than the entire configured cache budget
            return
        }

        val entity = HttpCacheEntity(
            key = keyHash,
            body = body,
            fetchedAt = now,
            expiresAt = now + effectiveFresh,
            staleUntil = now + effectiveFresh + effectiveStale,
            etag = etag,
            kind = kind.name,
            addonId = addonId?.takeIf { it.isNotBlank() },
            lastAccessedAt = now,
            sizeBytes = sizeBytes,
        )

        writeMutex.withLock {
            backend.upsert(entity)
            enforceSizeCapLocked(maxBytes)
        }
    }

    private suspend fun enforceSizeCapLocked(maxBytes: Long) {
        var total = backend.totalSizeBytes()
        if (total <= maxBytes) return
        var guard = 0
        while (total > maxBytes && guard < 24) {
            guard++
            val oldest = backend.oldestEntries(20)
            if (oldest.isEmpty()) break
            val keysToDelete = mutableListOf<String>()
            var freed = 0L
            for (row in oldest) {
                keysToDelete.add(row.key)
                freed += row.sizeBytes.coerceAtLeast(1L)
                if (total - freed <= maxBytes) break
            }
            backend.deleteKeys(keysToDelete)
            total = backend.totalSizeBytes()
        }
    }

    private fun logCache(
        kind: CacheKind,
        addonId: String?,
        status: CacheFetchStatus,
        ms: Long,
        extra: String? = null,
    ) {
        val addonLabel = addonId?.takeIf { it.isNotBlank() }?.let { AppLogger.maskText(it) } ?: "local"
        val note = if (!extra.isNullOrBlank()) " ($extra)" else ""
        val msg = "kind=${kind.name} addon=$addonLabel ${status.name} ${ms}ms$note"
        if (status == CacheFetchStatus.OFFLINE_STALE || status == CacheFetchStatus.FAIL) {
            AppLogger.cacheWarn(msg)
        } else {
            AppLogger.cache(msg)
        }
    }

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES = 150L * 1024L * 1024L
        const val DEFAULT_FETCH_TIMEOUT_MS = 10_000L
        const val EMPTY_RESULT_MAX_TTL_MS = 2L * 60L * 1000L

        fun sha256Key(rawKey: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(rawKey.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Application-wide persistent `http_cache` repository singleton.
 */
object HttpCacheRepository {

    private val engine = HttpCacheEngine()

    fun init(context: Context) {
        val db = HttpCacheDatabase.getInstance(context.applicationContext)
        engine.backend = RoomHttpCacheBackend(db.httpCacheDao())
        AppLogger.cache("http_cache initialized (Room maxMb=${PrefsStore.cacheMaxSizeMb.value})")
    }

    suspend fun <T> cachedFetch(
        key: String,
        kind: CacheKind,
        ttl: HttpCacheEngine.FetchTtl,
        addonId: String? = null,
        forceRefresh: Boolean = false,
        timeoutMs: Long = HttpCacheEngine.DEFAULT_FETCH_TIMEOUT_MS,
        alwaysRevalidateOnHit: Boolean = false,
        parser: (String) -> T?,
        onRefreshed: (suspend (T) -> Unit)? = null,
        fetcher: suspend (existingEtag: String?) -> HttpCacheEngine.RawFetchPayload?,
    ): HttpCacheEngine.FetchResult<T>? = engine.cachedFetch(
        key = key,
        kind = kind,
        ttl = ttl,
        addonId = addonId,
        forceRefresh = forceRefresh,
        timeoutMs = timeoutMs,
        alwaysRevalidateOnHit = alwaysRevalidateOnHit,
        parser = parser,
        onRefreshed = onRefreshed,
        fetcher = fetcher,
    )

    suspend inline fun <reified T> cachedFetchTyped(
        key: String,
        kind: CacheKind,
        ttl: HttpCacheEngine.FetchTtl,
        addonId: String? = null,
        forceRefresh: Boolean = false,
        timeoutMs: Long = HttpCacheEngine.DEFAULT_FETCH_TIMEOUT_MS,
        alwaysRevalidateOnHit: Boolean = false,
        noinline onRefreshed: (suspend (T) -> Unit)? = null,
        noinline fetcher: suspend (existingEtag: String?) -> HttpCacheEngine.RawFetchPayload?,
    ): HttpCacheEngine.FetchResult<T>? {
        val type = object : TypeToken<T>() {}.type
        return cachedFetchJson(
            key = key,
            kind = kind,
            ttl = ttl,
            type = type,
            addonId = addonId,
            forceRefresh = forceRefresh,
            timeoutMs = timeoutMs,
            alwaysRevalidateOnHit = alwaysRevalidateOnHit,
            onRefreshed = onRefreshed,
            fetcher = fetcher,
        )
    }

    suspend fun <T> cachedFetchJson(
        key: String,
        kind: CacheKind,
        ttl: HttpCacheEngine.FetchTtl,
        type: Type,
        addonId: String? = null,
        forceRefresh: Boolean = false,
        timeoutMs: Long = HttpCacheEngine.DEFAULT_FETCH_TIMEOUT_MS,
        alwaysRevalidateOnHit: Boolean = false,
        onRefreshed: (suspend (T) -> Unit)? = null,
        fetcher: suspend (existingEtag: String?) -> HttpCacheEngine.RawFetchPayload?,
    ): HttpCacheEngine.FetchResult<T>? = engine.cachedFetchJson(
        key = key,
        kind = kind,
        ttl = ttl,
        type = type,
        addonId = addonId,
        forceRefresh = forceRefresh,
        timeoutMs = timeoutMs,
        alwaysRevalidateOnHit = alwaysRevalidateOnHit,
        onRefreshed = onRefreshed,
        fetcher = fetcher,
    )

    suspend fun <T> putCachedObject(
        key: String,
        kind: CacheKind,
        value: T,
        ttl: HttpCacheEngine.FetchTtl,
        addonId: String? = null,
        etag: String? = null,
        isEmptyPayload: Boolean = false,
    ) = engine.putCachedObject(key, kind, value, ttl, addonId, etag, isEmptyPayload)

    suspend inline fun <reified T> getCachedTyped(
        key: String,
        kind: CacheKind,
        allowStale: Boolean = true,
        allowExpiredOffline: Boolean = false,
        addonId: String? = null,
    ): HttpCacheEngine.FetchResult<T>? {
        val type = object : TypeToken<T>() {}.type
        return getCachedObject(key, kind, type, allowStale, allowExpiredOffline, addonId)
    }

    suspend fun <T> getCachedObject(
        key: String,
        kind: CacheKind,
        type: Type,
        allowStale: Boolean = true,
        allowExpiredOffline: Boolean = false,
        addonId: String? = null,
    ): HttpCacheEngine.FetchResult<T>? = engine.getCachedObject(
        key = key,
        kind = kind,
        type = type,
        allowStale = allowStale,
        allowExpiredOffline = allowExpiredOffline,
        addonId = addonId,
    )

    suspend fun invalidateKey(key: String, kind: CacheKind) = engine.invalidateKey(key, kind)
    suspend fun invalidateKind(kind: CacheKind) = engine.invalidateKind(kind)
    suspend fun invalidateAddon(addonId: String) = engine.invalidateAddon(addonId)

    suspend fun clearAll() {
        engine.clearAll()
        PersistentApiCache.clearAll()
    }

    suspend fun getStatsSnapshot(): HttpCacheEngine.CacheStatsSnapshot = engine.getStatsSnapshot()
    fun resetSessionCounters() = engine.resetSessionCounters()
}
