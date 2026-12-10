package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.model.AddonConfig
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class HttpClientAndSeriesMergeTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        HttpClients.setStandardClientForTest(null)
    }

    @After
    fun tearDown() {
        HttpClients.setStandardClientForTest(null)
        server.shutdown()
    }

    @Test
    fun `concurrentIdenticalGetRequestsAreDeduplicatedIntoOneServerCall`() = runBlocking {
        val serverHits = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                serverHits.incrementAndGet()
                return MockResponse()
                    .setResponseCode(200)
                    .setBodyDelay(80, TimeUnit.MILLISECONDS)
                    .setBody("""{"ok":true}""")
            }
        }
        val url = server.url("/catalog/movie/top.json").toString()

        val results = (1..4).map {
            async(Dispatchers.IO) {
                HttpClients.getStringWithMeta(url)
            }
        }.awaitAll()

        assertEquals(1, serverHits.get())
        results.forEach { res ->
            assertTrue(res.isSuccess)
            assertEquals("""{"ok":true}""", res.body)
        }
    }

    @Test
    fun `httpClientRetriesOnceOn503ThenSucceeds`() = runBlocking {
        val calls = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (calls.incrementAndGet() == 1) {
                    MockResponse().setResponseCode(503).setBody("Temporarily Unavailable")
                } else {
                    MockResponse().setResponseCode(200).setBody("""{"status":"ok"}""")
                }
            }
        }

        // Verify the exact standardClient configuration includes our single 5xx retry
        val res = HttpClients.getStringWithMeta(server.url("/retry-test").toString())
        assertTrue(res.isSuccess)
        assertEquals("""{"status":"ok"}""", res.body)
        assertEquals(2, calls.get())
    }

    @Test
    fun `healthCheckProbesHeadAndFallsBackToRangeOn405`() = runBlocking {
        val sawHead = AtomicInteger(0)
        val sawRangeGet = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/live.mp4" -> MockResponse().setResponseCode(200)
                    "/no-head.mp4" -> {
                        if (request.method == "HEAD") {
                            sawHead.incrementAndGet()
                            MockResponse().setResponseCode(405)
                        } else {
                            sawRangeGet.incrementAndGet()
                            assertEquals("bytes=0-0", request.getHeader("Range"))
                            MockResponse().setResponseCode(206).setBody("x")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        assertTrue(HttpClients.checkStreamUrlHealthy(server.url("/live.mp4").toString()))
        assertTrue(HttpClients.checkStreamUrlHealthy(server.url("/no-head.mp4").toString()))
        assertFalse(HttpClients.checkStreamUrlHealthy(server.url("/expired.mp4").toString()))
        assertEquals(1, sawHead.get())
        assertEquals(1, sawRangeGet.get())
    }

    @Test
    fun `progressiveSeriesMetaMergeEmitsFastestAddonFirstAndUpgradesWhenSlowerAddonsFinish`() = runBlocking {
        val fastAddon = AddonConfig(id = "fast", name = "Fast Addon", manifestUrl = "https://fast.local/manifest.json")
        val richSlowAddon = AddonConfig(id = "rich", name = "Rich Addon", manifestUrl = "https://rich.local/manifest.json")
        val deadSlowAddon = AddonConfig(id = "dead", name = "Dead Slow", manifestUrl = "https://dead.local/manifest.json")

        val fastMeta = Meta(
            id = "tt777",
            imdbId = "tt777",
            type = "series",
            name = "Fast Show",
            seasons = listOf(Season(seasonNumber = 1, name = "Season 1", episodeCount = 1)),
            videos = listOf(Video(id = "tt777:1:1", season = 1, episode = 1, title = "Ep 1")),
        )
        val richMeta = Meta(
            id = "tt777",
            imdbId = "tt777",
            type = "series",
            name = "Fast Show",
            description = "Full synopsis from rich addon.",
            cast = listOf(CastMember(name = "Lead Actor", character = "Hero")),
            seasons = listOf(
                Season(seasonNumber = 1, name = "Season 1", episodeCount = 1),
                Season(seasonNumber = 2, name = "Season 2", episodeCount = 1),
            ),
            videos = listOf(
                Video(id = "tt777:1:1", season = 1, episode = 1, title = "Ep 1"),
                Video(id = "tt777:2:1", season = 2, episode = 1, title = "Season 2 Ep 1"),
            ),
        )

        val emissions = mutableListOf<Meta>()
        val startedAt = System.currentTimeMillis()
        val finalMerged = StremioAddonManager.mergeProgressiveMetaTasks(
            id = "tt777",
            type = "series",
            perAddonTimeoutMs = 250L,
            tasks = listOf(
                fastAddon to {
                    delay(10L)
                    fastMeta
                },
                richSlowAddon to {
                    delay(90L)
                    richMeta
                },
                deadSlowAddon to {
                    delay(5_000L) // Exceeds perAddonTimeoutMs (250ms) and must be cut off
                    fastMeta
                },
            ),
            onPartial = { partial -> emissions.add(partial) },
        )
        val totalElapsed = System.currentTimeMillis() - startedAt

        assertNotNull(finalMerged)
        // Did not block for 5,000ms deadSlowAddon
        assertTrue("Expected timeout isolation < 1500ms, got ${totalElapsed}ms", totalElapsed < 1_500L)
        // Emitted first partial immediately (1 video), then upgraded to merged (2 videos + cast + description)
        assertEquals(2, emissions.size)
        assertEquals(1, emissions.first().safeVideos.size)
        assertEquals(2, emissions.last().safeVideos.size)
        assertEquals("Full synopsis from rich addon.", finalMerged!!.description)
        assertEquals(1, finalMerged.safeCast.size)
        assertEquals(2, finalMerged.safeSeasons.size)
    }

    @Test
    fun `mergeProgressiveMetaTasks ignores Bingecat promo stub and prioritizes Cinemeta title`() = runBlocking {
        val bingecatAddon = AddonConfig(id = "bingecat-ai", name = "Bingecat AI", manifestUrl = "https://bingecat.com/manifest.json")
        val cinemetaAddon = AddonConfig(id = "cinemeta", name = "Cinemeta", manifestUrl = "https://v3-cinemeta.strem.io/manifest.json")

        val promoMeta = Meta(
            id = "bingecat-onboarding",
            type = "movie",
            name = "Bingecat AI Assistant - Moafew21",
            description = "AI-generated movie and series catalogs personalized for you",
        )
        val realMeta = Meta(
            id = "tt0120653",
            type = "movie",
            name = "The Bible Collection: David",
            description = "The story of King David.",
        )

        val emissions = mutableListOf<Meta>()
        val finalMerged = StremioAddonManager.mergeProgressiveMetaTasks(
            id = "tt0120653",
            type = "movie",
            perAddonTimeoutMs = 250L,
            tasks = listOf(
                bingecatAddon to {
                    delay(5L)
                    promoMeta
                },
                cinemetaAddon to {
                    delay(30L)
                    realMeta
                },
            ),
            onPartial = { emissions.add(it) },
        )

        assertNotNull(finalMerged)
        assertEquals(1, emissions.size)
        assertEquals("The Bible Collection: David", finalMerged?.name)
    }
}
