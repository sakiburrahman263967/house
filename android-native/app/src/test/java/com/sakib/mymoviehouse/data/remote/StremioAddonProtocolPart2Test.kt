package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.BehaviorHints
import com.sakib.mymoviehouse.data.model.ProxyHeaders
import com.sakib.mymoviehouse.data.model.Stream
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
import java.util.concurrent.TimeUnit

/** Stage 1a-2 Part A: additional protocol cases. CI-compiled; not runtime-tested. */
class StremioAddonProtocolPart2Test {

    private lateinit var server: MockWebServer
    private val client = StremioAddonClient()

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    private fun addon(manifestPath: String): AddonConfig =
        AddonConfig(id = "t", name = "t", manifestUrl = server.url(manifestPath).toString())

    @Test fun cinemetaLikeAssertsTtIdsAndVideosParsed() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"id\":\"com.cinemeta\",\"name\":\"Cinemeta\",\"resources\":[\"catalog\",\"meta\",\"stream\"],\"types\":[\"series\"],\"catalogs\":[]}"))
        server.enqueue(MockResponse().setBody("{\"meta\":{\"id\":\"tt0903747\",\"type\":\"series\",\"name\":\"Breaking Bad\",\"videos\":[{\"id\":\"tt0903747:1:1\",\"season\":1,\"episode\":1,\"title\":\"Pilot\"},{\"id\":\"tt0903747:1:2\",\"season\":1,\"episode\":2,\"title\":\"Cats\"},{\"id\":\"tt0903747:2:1\",\"season\":2,\"episode\":1,\"title\":\"Seven Thirty-Seven\"}]}}"))
        val m = client.fetchMetaFromAddon(addon("/manifest.json"), "series", "tt0903747")
        assertNotNull(m)
        assertEquals("tt0903747", m?.id)
        assertTrue(m!!.safeVideos.any { it.id == "tt0903747:1:1" })
        assertEquals(3, m.safeVideos.size)
    }

    @Test fun tmdbStyleAddonStreamRequestUsesTmdbPrefixedId() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"id\":\"tmdb\",\"name\":\"TMDB\",\"resources\":[\"meta\",\"stream\"],\"catalogs\":[]}"))
        server.enqueue(MockResponse().setBody("{\"streams\":[]}"))
        client.fetchManifest(addon("/manifest.json"), forceRefresh = true)
        runCatching { client.fetchStreamsFromAddons(listOf(addon("/manifest.json")), "movie", "tmdb:123") }
        var saw = false
        while (true) {
            val req = server.takeRequest(1, TimeUnit.SECONDS) ?: break
            if ((req.path ?: "").contains("tmdb:123")) saw = true
        }
        assertTrue(saw)
    }

    @Test fun seriesCustomVideoIdStreamRequestUsesVideoIdExactly() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"id\":\"x\",\"name\":\"X\",\"resources\":[\"stream\"],\"catalogs\":[]}"))
        server.enqueue(MockResponse().setBody("{\"streams\":[]}"))
        client.fetchManifest(addon("/manifest.json"), forceRefresh = true)
        val customVideoId = "weird-series-xyz-S3-E7-custom"
        runCatching { client.fetchStreamsFromAddons(listOf(addon("/manifest.json")), "series", customVideoId) }
        var saw = false
        while (true) {
            val req = server.takeRequest(1, TimeUnit.SECONDS) ?: break
            if ((req.path ?: "").contains(customVideoId)) saw = true
        }
        assertTrue(saw)
    }

    @Test fun streamWithProxyHeadersParsedAndExposed() {
        val st = Stream(url = "https://cdn.example.com/v.mp4", name = "X", behaviorHints = BehaviorHints(proxyHeaders = ProxyHeaders(request = mapOf("Referer" to "https://ref.example", "User-Agent" to "UA"))))
        val r = StreamUrlResolver.resolve(st)
        assertNotNull(r)
        assertEquals("https://ref.example", r!!.headers["Referer"])
        assertEquals("UA", r.headers["User-Agent"])
    }

    @Test fun infoHashOnlyStreamKeptNotPlayableWithReason() {
        val st = Stream(infoHash = "0123456789abcdef0123456789abcdef01234567", title = "X 1080p")
        val r = StreamUrlResolver.resolve(st)
        assertNotNull(r)
        assertFalse(r!!.isPlayable)
        assertFalse(r.isDownloadable)
        assertTrue(!r.disabledReason.isNullOrBlank())
    }
}
