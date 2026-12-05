package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PersistentApiCache
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.local.cache.HttpCacheRepository
import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.remote.StremioAddonClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class LiveAddonCacheInvalidationTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        PersistentApiCache.clearAll()
        PersistentApiCache.flushIoForTest()
        runBlocking { HttpCacheRepository.clearAll() }
    }

    @After
    fun tearDown() {
        server.shutdown()
        PersistentApiCache.clearAll()
        PersistentApiCache.flushIoForTest()
        runBlocking { HttpCacheRepository.clearAll() }
    }

    @Test
    fun invalidateManifestCacheForcesFreshFetch() = runBlocking {
        val hits = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = hits.incrementAndGet()
                return MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"id":"com.example.test","name":"Addon v$n","catalogs":[]}""")
            }
        }

        val client = StremioAddonClient()
        val addon = AddonConfig(
            id = "test-addon",
            name = "Test Addon",
            manifestUrl = server.url("/manifest.json").toString(),
            enabled = true,
        )

        val first = client.fetchManifest(addon)
        val cached = client.fetchManifest(addon)
        assertNotNull(first)
        assertEquals("Addon v1", first?.name)
        assertEquals("Addon v1", cached?.name)
        assertEquals(1, hits.get())

        client.invalidateManifestCache(addon.manifestUrl)
        PersistentApiCache.flushIoForTest()
        val reloaded = client.fetchManifest(addon)
        assertNotNull(reloaded)
        assertEquals("Addon v2", reloaded?.name)
        assertEquals(2, hits.get())
    }

    @Test
    fun saveAddonsEmitsFlowAndBumpsSourcesVersion() {
        val beforeVersion = LocalSourcesStore.sourcesVersionFlow.value
        val sample = listOf(
            AddonConfig(id = "cinemeta", name = "Cinemeta", manifestUrl = "https://v3-cinemeta.strem.io/manifest.json", enabled = true),
            AddonConfig(id = "custom-1", name = "Torrentio", manifestUrl = "https://torrentio.strem.fun/manifest.json", enabled = true),
        )
        LocalSourcesStore.saveAddons(sample)

        assertEquals(2, LocalSourcesStore.addonsFlow.value.size)
        assertTrue(LocalSourcesStore.sourcesVersionFlow.value > beforeVersion)
    }

    @Test
    fun homeSectionsFlowEmitsOnUpdateAndClear() {
        PrefsStore.setEnabledHomeSections(listOf("addon1:movie:top", "addon1:series:top"))
        assertEquals(listOf("addon1:movie:top", "addon1:series:top"), PrefsStore.homeSectionsFlow.value)

        PrefsStore.clearEnabledHomeSections()
        assertTrue(PrefsStore.homeSectionsFlow.value.isEmpty())
    }
}
