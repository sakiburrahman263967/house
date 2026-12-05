package com.sakib.mymoviehouse.data.local.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class HttpCacheRepositoryTest {

    private fun newEngine(
        backend: InMemoryHttpCacheBackend = InMemoryHttpCacheBackend(),
        clock: AtomicLong = AtomicLong(1_000_000L),
        maxBytes: Long = 150L * 1024L * 1024L,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ): HttpCacheEngine = HttpCacheEngine(
        backend = backend,
        clockMs = { clock.get() },
        maxSizeBytesProvider = { maxBytes },
        backgroundScope = scope,
    )

    @Test
    fun `freshHitReturnsImmediatelyWithoutCallingFetcher`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val clock = AtomicLong(10_000L)
        val engine = newEngine(backend = backend, clock = clock)
        val ttl = HttpCacheEngine.FetchTtl(freshMs = 60_000L, staleMs = 600_000L)

        engine.putCachedObject(
            key = "catalog|top_movies",
            kind = CacheKind.CATALOG,
            value = listOf("Inception", "Interstellar"),
            ttl = ttl,
            addonId = "cinemeta",
        )

        clock.set(30_000L) // within fresh 60s
        val networkCalls = AtomicInteger(0)
        val res = engine.cachedFetchTyped<List<String>>(
            key = "catalog|top_movies",
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "cinemeta",
            fetcher = {
                networkCalls.incrementAndGet()
                HttpCacheEngine.RawFetchPayload("""["Newer"]""")
            },
        )

        assertNotNull(res)
        assertEquals(CacheFetchStatus.HIT_FRESH, res!!.status)
        assertFalse(res.isStale)
        assertEquals(listOf("Inception", "Interstellar"), res.value)
        assertEquals(0, networkCalls.get())
    }

    @Test
    fun `staleHitReturnsImmediatelyAndRefreshesInBackgroundUpdatingCache`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val backend = InMemoryHttpCacheBackend()
        val clock = AtomicLong(1_000L)
        val engine = newEngine(
            backend = backend,
            clock = clock,
            scope = CoroutineScope(SupervisorJob() + testDispatcher),
        )
        val ttl = HttpCacheEngine.FetchTtl(freshMs = 10_000L, staleMs = 100_000L)

        engine.putCachedObject(
            key = "meta|tt100",
            kind = CacheKind.META,
            value = mapOf("title" to "Old Title"),
            ttl = ttl,
            addonId = "cinemeta",
        )

        // Advance past freshMs (10s) into stale window (15s)
        clock.set(15_000L)
        val refreshedSignal = CompletableDeferred<Map<String, String>>()
        val networkCalls = AtomicInteger(0)

        val immediate = engine.cachedFetchTyped<Map<String, String>>(
            key = "meta|tt100",
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "cinemeta",
            onRefreshed = { fresh -> refreshedSignal.complete(fresh) },
            fetcher = {
                networkCalls.incrementAndGet()
                HttpCacheEngine.RawFetchPayload("""{"title":"Updated Title"}""", etag = "\"v2\"")
            },
        )

        assertNotNull(immediate)
        assertEquals(CacheFetchStatus.HIT_STALE, immediate!!.status)
        assertTrue(immediate.isStale)
        assertEquals("Old Title", immediate.value["title"])

        // Let background refresh complete
        advanceUntilIdle()
        val pushedUpdate = withTimeout(2_000L) { refreshedSignal.await() }
        assertEquals("Updated Title", pushedUpdate["title"])
        assertEquals(1, networkCalls.get())

        // Subsequent read is now a fresh hit with the updated value
        val nextRead = engine.cachedFetchTyped<Map<String, String>>(
            key = "meta|tt100",
            kind = CacheKind.META,
            ttl = ttl,
            addonId = "cinemeta",
            fetcher = {
                networkCalls.incrementAndGet()
                null
            },
        )
        assertEquals(CacheFetchStatus.HIT_FRESH, nextRead?.status)
        assertEquals("Updated Title", nextRead?.value?.get("title"))
        assertEquals(1, networkCalls.get())
    }

    @Test
    fun `missFetchesStoresAndReturnsValue`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val clock = AtomicLong(50_000L)
        val engine = newEngine(backend = backend, clock = clock)
        val ttl = HttpCacheEngine.FetchTtl(freshMs = 60_000L, staleMs = 120_000L)
        val calls = AtomicInteger(0)

        val first = engine.cachedFetchTyped<List<String>>(
            key = "subs|tt999",
            kind = CacheKind.SUBTITLES,
            ttl = ttl,
            addonId = "moviebox-subs",
            fetcher = {
                calls.incrementAndGet()
                HttpCacheEngine.RawFetchPayload("""["English.srt","Bangla.srt"]""")
            },
        )
        assertNotNull(first)
        assertEquals(CacheFetchStatus.MISS, first!!.status)
        assertFalse(first.isStale)
        assertEquals(listOf("English.srt", "Bangla.srt"), first.value)
        assertEquals(1, calls.get())
        assertEquals(1, backend.totalCount())

        val second = engine.cachedFetchTyped<List<String>>(
            key = "subs|tt999",
            kind = CacheKind.SUBTITLES,
            ttl = ttl,
            addonId = "moviebox-subs",
            fetcher = {
                calls.incrementAndGet()
                HttpCacheEngine.RawFetchPayload("""["ShouldNotRun"]""")
            },
        )
        assertEquals(CacheFetchStatus.HIT_FRESH, second?.status)
        assertEquals(1, calls.get())
    }

    @Test
    fun `networkFailureWithCachedCopyReturnsOfflineStaleInsteadOfNull`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val clock = AtomicLong(1_000L)
        val engine = newEngine(backend = backend, clock = clock)
        val ttl = HttpCacheEngine.FetchTtl(freshMs = 5_000L, staleMs = 10_000L)

        engine.putCachedObject(
            key = "catalog|offline_row",
            kind = CacheKind.CATALOG,
            value = listOf("Cached Movie"),
            ttl = ttl,
            addonId = "tmdb",
        )

        // Advance well beyond staleUntil (past 16_000ms)
        clock.set(500_000L)

        val fallback = engine.cachedFetchTyped<List<String>>(
            key = "catalog|offline_row",
            kind = CacheKind.CATALOG,
            ttl = ttl,
            addonId = "tmdb",
            fetcher = { throw java.io.IOException("No internet") },
        )

        assertNotNull(fallback)
        assertEquals(CacheFetchStatus.OFFLINE_STALE, fallback!!.status)
        assertTrue(fallback.isStale)
        assertEquals(listOf("Cached Movie"), fallback.value)
    }

    @Test
    fun `emptyPayloadIsCappedAtTwoMinutesFreshTtlWithZeroStaleWindow`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val clock = AtomicLong(100_000L)
        val engine = newEngine(backend = backend, clock = clock)
        val longTtl = HttpCacheEngine.FetchTtl(
            freshMs = 12L * 60L * 60_000L,
            staleMs = 30L * 24L * 60L * 60_000L,
        )

        val res = engine.cachedFetchTyped<List<String>>(
            key = "streams|empty_item",
            kind = CacheKind.STREAMS,
            ttl = longTtl,
            addonId = "torrentio",
            fetcher = {
                HttpCacheEngine.RawFetchPayload(body = "[]", isEmptyPayload = true)
            },
        )
        assertEquals(CacheFetchStatus.MISS, res?.status)

        val hashedKey = HttpCacheEngine.sha256Key("${CacheKind.STREAMS.name}|streams|empty_item")
        val stored = backend.getByKey(hashedKey)
        assertNotNull(stored)
        assertEquals(100_000L + HttpCacheEngine.EMPTY_RESULT_MAX_TTL_MS, stored!!.expiresAt)
        assertEquals(stored.expiresAt, stored.staleUntil)

        // Advance past 2 minutes + network still returns empty -> miss refreshes instead of serving stale 12h empty
        clock.set(100_000L + HttpCacheEngine.EMPTY_RESULT_MAX_TTL_MS + 1_000L)
        val refetchCalls = AtomicInteger(0)
        val afterTwoMin = engine.cachedFetchTyped<List<String>>(
            key = "streams|empty_item",
            kind = CacheKind.STREAMS,
            ttl = longTtl,
            addonId = "torrentio",
            fetcher = {
                refetchCalls.incrementAndGet()
                HttpCacheEngine.RawFetchPayload(body = """["https://cdn.example/video.mkv"]""", isEmptyPayload = false)
            },
        )
        assertEquals(1, refetchCalls.get())
        assertEquals(CacheFetchStatus.MISS, afterTwoMin?.status)
        assertEquals(listOf("https://cdn.example/video.mkv"), afterTwoMin?.value)
    }

    @Test
    fun `authHeaderResponsesAreNeverPersistedToSharedCache`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val engine = newEngine(backend = backend)
        val ttl = HttpCacheEngine.FetchTtl(freshMs = 60_000L, staleMs = 60_000L)

        val result = engine.cachedFetchTyped<List<String>>(
            key = "streams|emby_private",
            kind = CacheKind.STREAMS,
            ttl = ttl,
            addonId = "emby",
            fetcher = {
                HttpCacheEngine.RawFetchPayload(
                    body = """["https://emby.local/video.mkv?api_key=secret"]""",
                    hasAuthHeader = true,
                )
            },
        )

        assertEquals(listOf("https://emby.local/video.mkv?api_key=secret"), result?.value)
        assertEquals(0, backend.totalCount())
    }

    @Test
    fun `lruEvictionRemovesOldestAccessedEntriesWhenOverBudget`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val clock = AtomicLong(1_000L)
        // Budget fits ~2500 bytes (2 entries of ~1100 bytes, evicts 1 when 3rd inserted)
        val engine = newEngine(backend = backend, clock = clock, maxBytes = 2_400L)
        val ttl = HttpCacheEngine.FetchTtl(freshMs = 60_000L, staleMs = 60_000L)

        val payload1 = "A".repeat(1_000)
        val payload2 = "B".repeat(1_000)
        val payload3 = "C".repeat(1_000)

        engine.putCachedObject("k1", CacheKind.OTHER, payload1, ttl)
        clock.set(2_000L)
        engine.putCachedObject("k2", CacheKind.OTHER, payload2, ttl)

        // Touch k1 at t=3000 so k2 (lastAccessedAt=2000) becomes LRU victim
        clock.set(3_000L)
        val hit1 = engine.getCachedObject<String>("k1", CacheKind.OTHER, String::class.java)
        assertNotNull(hit1)

        clock.set(4_000L)
        engine.putCachedObject("k3", CacheKind.OTHER, payload3, ttl)

        assertTrue(backend.totalSizeBytes() <= 2_400L)
        assertNotNull(engine.getCachedObject<String>("k1", CacheKind.OTHER, String::class.java))
        assertNull(engine.getCachedObject<String>("k2", CacheKind.OTHER, String::class.java))
        assertNotNull(engine.getCachedObject<String>("k3", CacheKind.OTHER, String::class.java))
    }

    @Test
    fun `sha256KeyPreventsTokenizedUrlsFromBeingStoredInPlaintext`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val engine = newEngine(backend = backend)
        val secretUrl = "https://addon.secret.host/stream/tt1234.json?token=SUPER_SECRET_TOKEN_9988"

        engine.putCachedObject(
            key = secretUrl,
            kind = CacheKind.STREAMS,
            value = mapOf("ok" to true),
            ttl = HttpCacheEngine.FetchTtl(60_000L, 60_000L),
            addonId = "secret-addon",
        )

        val rows = backend.oldestEntries(10)
        assertEquals(1, rows.size)
        val storedKey = rows.first().key
        assertEquals(64, storedKey.length)
        assertFalse(storedKey.contains("SUPER_SECRET_TOKEN"))
        assertFalse(storedKey.contains("addon.secret.host"))
        assertEquals(HttpCacheEngine.sha256Key("${CacheKind.STREAMS.name}|$secretUrl"), storedKey)
    }

    @Test
    fun `concurrentMissesForSameKeyShareSingleInFlightFetch`() = runBlocking {
        val backend = InMemoryHttpCacheBackend()
        val engine = newEngine(backend = backend)
        val ttl = HttpCacheEngine.FetchTtl(60_000L, 60_000L)
        val networkHits = AtomicInteger(0)

        val results = (1..5).map {
            async(Dispatchers.IO) {
                engine.cachedFetchTyped<Map<String, String>>(
                    key = "dedup|same_meta",
                    kind = CacheKind.META,
                    ttl = ttl,
                    addonId = "cinemeta",
                    fetcher = {
                        networkHits.incrementAndGet()
                        delay(80L)
                        HttpCacheEngine.RawFetchPayload("""{"name":"DedupMovie"}""")
                    },
                )
            }
        }.awaitAll()

        assertEquals(1, networkHits.get())
        results.forEach { res ->
            assertEquals("DedupMovie", res?.value?.get("name"))
        }
    }
}
