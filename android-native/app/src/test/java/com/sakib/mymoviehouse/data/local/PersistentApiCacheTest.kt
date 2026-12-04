package com.sakib.mymoviehouse.data.local

import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.Meta
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PersistentApiCacheTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("mmh_api_cache_test").toFile()
        PersistentApiCache.initForTest(tempDir)
    }

    @After
    fun tearDown() {
        PersistentApiCache.clearAll()
        PersistentApiCache.flushIoForTest()
        tempDir.deleteRecursively()
    }

    @Test
    fun `persisted catalogs survive memory clear and simulate cold restart`() {
        val sampleCatalogs = listOf(
            Catalog(
                addonId = "cinemeta",
                id = "top",
                type = "movie",
                name = "Top Movies",
                items = listOf(Meta(id = "tt1375666", name = "Inception", type = "movie")),
            )
        )

        PersistentApiCache.put(
            namespace = "home_snapshot",
            key = "sig_abc",
            value = sampleCatalogs,
            ttlMs = 60_000L,
        )
        PersistentApiCache.flushIoForTest()

        // Re-initialize against the same directory to wipe in-memory map (cold app launch)
        PersistentApiCache.initForTest(tempDir)

        val restored = PersistentApiCache.getTyped<List<Catalog>>("home_snapshot", "sig_abc")
        assertNotNull(restored)
        assertFalse(restored!!.isExpired)
        assertEquals(1, restored.value.size)
        assertEquals("Top Movies", restored.value.first().name)
        assertEquals("tt1375666", restored.value.first().safeItems.first().id)
    }

    @Test
    fun `expired entries are hidden by default but returned when allowStale is true`() {
        PersistentApiCache.putRawJson(
            namespace = "addon_manifest",
            key = "https://example.com/manifest.json",
            payloadJson = """{"id":"org.test","name":"Test Addon"}""",
            ttlMs = 5L,
        )
        PersistentApiCache.flushIoForTest()
        Thread.sleep(20L)

        // Wipe memory to verify disk stale fallback also works
        PersistentApiCache.initForTest(tempDir)

        assertNull(PersistentApiCache.getRawJson("addon_manifest", "https://example.com/manifest.json", allowStale = false))

        val stale = PersistentApiCache.getRawJson("addon_manifest", "https://example.com/manifest.json", allowStale = true)
        assertNotNull(stale)
        assertTrue(stale!!.isExpired)
        assertTrue(stale.value.contains("Test Addon"))
    }

    @Test
    fun `invalidateNamespace and clearAll remove entries and update stats`() {
        PersistentApiCache.putRawJson("ns_a", "k1", """{"ok":1}""", 60_000L)
        PersistentApiCache.putRawJson("ns_b", "k2", """{"ok":2}""", 60_000L)
        PersistentApiCache.flushIoForTest()

        assertEquals(2, PersistentApiCache.getCacheStats().first)

        PersistentApiCache.invalidateNamespace("ns_a")
        PersistentApiCache.flushIoForTest()
        assertNull(PersistentApiCache.getRawJson("ns_a", "k1"))
        assertNotNull(PersistentApiCache.getRawJson("ns_b", "k2"))

        PersistentApiCache.clearAll()
        PersistentApiCache.flushIoForTest()
        assertEquals(0, PersistentApiCache.getCacheStats().first)
        assertNull(PersistentApiCache.getRawJson("ns_b", "k2"))
    }
}
