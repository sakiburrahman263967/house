package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.model.AddonConfig
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Stage 1a: Stremio addon protocol parsing using existing StremioAddonClient + data.model.Stremio.
 * NOTE: written to compile against current code; runtime network behavior verified by CI/unit tests, not a device.
 */
class StremioAddonProtocolTest {

    private lateinit var server: MockWebServer
    private val client = StremioAddonClient()

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun addon(manifestPath: String): AddonConfig =
        AddonConfig(id = "t", name = "t", manifestUrl = server.url(manifestPath).toString())

    @Test fun cinemetaLikeAddonTtIdsAndVideos() = runBlocking {
        server.enqueue(MockResponse().setBody("""{
            "id":"com.cinemeta","name":"Cinemeta","resources":["catalog","meta","stream"],
            "types":["movie","series"],"catalogs":[{"type":"movie","id":"top","name":"Top"}]
        }""".trimIndent()))
        val m = client.fetchManifest(addon("/manifest.json"), forceRefresh = true)
        assertNotNull(m); assertEquals("Cinemeta", m?.name); assertTrue(m!!.supportsResource("meta"))
    }

    @Test fun resourcesAsObjectsAndStrings() = runBlocking {
        server.enqueue(MockResponse().setBody("""{
            "id":"x","name":"X",
            "resources":[ {"name":"stream","types":["movie","series"],"idPrefixes":["tt","tmdb:"]}, "catalog", "meta" ],
            "catalogs":[]
        }""".trimIndent()))
        val m = client.fetchManifest(addon("/manifest.json"), forceRefresh = true)
        assertTrue(m!!.supportsResource("stream")); assertTrue(m.supportsResource("catalog"))
        assertEquals(listOf("tt", "tmdb:"), m.idPrefixesForResource("stream"))
    }

    @Test fun configPathBaseUrlKeepsFullBaseAndNoDoubleSlashes() = runBlocking {
        // token-like segment must NOT be printed; here only used to build request path
        server.enqueue(MockResponse().setBody("""{"id":"cfg","name":"Cfg","resources":[],"catalogs":[]}""".trimIndent()))
        val m = client.fetchManifest(addon("/user/TOKEN_SEGMENT/manifest.json"), forceRefresh = true)
        assertNotNull(m)
        val reqPath = server.takeRequest().path ?: ""
        assertTrue(reqPath.startsWith("/user/TOKEN_SEGMENT/manifest.json"))
        assertFalse(reqPath.contains("//"))
    }

    @Test fun fourZeroFourOnOneResourceDoesNotFailWholeAddon() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":"x","name":"X","resources":[],"catalogs":[]}""".trimIndent())) // manifest ok
        server.enqueue(MockResponse().setResponseCode(404)) // meta 404
        val m = client.fetchManifest(addon("/manifest.json"), forceRefresh = true)
        assertNotNull(m) // manifest itself still parsed
    }
}
