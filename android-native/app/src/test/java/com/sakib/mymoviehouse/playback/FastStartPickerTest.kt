package com.sakib.mymoviehouse.playback

import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.DownloadEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FastStartPickerTest {

    @Before
    fun setUp() {
        HostProbeCache.clear()
        HostLatencyTracker.clear()
    }

    @After
    fun tearDown() {
        HostProbeCache.clear()
        HostLatencyTracker.clear()
    }

    private fun stream(
        url: String,
        quality: String = "1080p",
        sizeBadge: String? = "1.8 GB",
        isHls: Boolean = false,
        isEmbed: Boolean = false,
        language: String = "English",
        addonId: String = "torrentio",
    ): ResolvedStream = ResolvedStream(
        playableUrl = url,
        rawUrl = url,
        serverLabel = "Direct",
        addonLabel = addonId,
        addonId = addonId,
        qualityBadge = quality,
        sizeBadge = sizeBadge,
        languageLabel = language,
        audioLangs = listOf(language),
        isHls = isHls,
        isEmbed = isEmbed,
        isDirect = !isHls && !isEmbed,
        isPlayable = true,
        isDownloadable = !isHls && !isEmbed,
    )

    @Test
    fun `fast start picks fastest healthy stream over largest remux`() {
        val giantSlow = stream(
            url = "https://slow-remux.example.com/movie.mkv",
            quality = "4K",
            sizeBadge = "48 GB",
        )
        val fastHealthy = stream(
            url = "https://fast-cdn.example.com/movie.mp4",
            quality = "1080p",
            sizeBadge = "1.9 GB",
        )
        val probes = mapOf(
            giantSlow.playableUrl to StreamProbeResult(
                url = giantSlow.playableUrl,
                host = "slow-remux.example.com",
                alive = true,
                ttfbMs = 1850L,
            ),
            fastHealthy.playableUrl to StreamProbeResult(
                url = fastHealthy.playableUrl,
                host = "fast-cdn.example.com",
                alive = true,
                ttfbMs = 75L,
            ),
        )

        val picked = DownloadEngine.pickFastestStreamingSource(
            streams = listOf(giantSlow, fastHealthy),
            mode = PlaybackMode.FAST_START,
            probeResults = probes,
        )

        assertNotNull(picked)
        assertEquals(fastHealthy.playableUrl, picked!!.stream.playableUrl)
        assertEquals(75L, picked.effectiveLatencyMs)
    }

    @Test
    fun `fast start skips dead probed candidate`() {
        val deadFastestBefore = stream(
            url = "https://dead-host.example.com/1080p.mp4",
            quality = "1080p",
            sizeBadge = "2.0 GB",
        )
        val aliveBackup = stream(
            url = "https://alive-host.example.com/720p.mp4",
            quality = "720p",
            sizeBadge = "1.1 GB",
        )
        val probes = mapOf(
            deadFastestBefore.playableUrl to StreamProbeResult(
                url = deadFastestBefore.playableUrl,
                host = "dead-host.example.com",
                alive = false,
                ttfbMs = 3000L,
                error = "HTTP 503",
            ),
            aliveBackup.playableUrl to StreamProbeResult(
                url = aliveBackup.playableUrl,
                host = "alive-host.example.com",
                alive = true,
                ttfbMs = 190L,
            ),
        )

        val picked = FastStartPicker.pickFastestStream(
            streams = listOf(deadFastestBefore, aliveBackup),
            mode = PlaybackMode.FAST_START,
            probeResults = probes,
        )

        assertNotNull(picked)
        assertEquals(aliveBackup.playableUrl, picked!!.stream.playableUrl)
    }

    @Test
    fun `highest quality prefers 4k while data saver prefers compact stream`() {
        val compact = stream(
            url = "https://cdn-a.example.com/720p.mp4",
            quality = "720p",
            sizeBadge = "900 MB",
        )
        val uhd = stream(
            url = "https://cdn-b.example.com/4k.mkv",
            quality = "4K",
            sizeBadge = "14 GB",
        )
        val probes = mapOf(
            compact.playableUrl to StreamProbeResult(compact.playableUrl, "cdn-a.example.com", true, 160L),
            uhd.playableUrl to StreamProbeResult(uhd.playableUrl, "cdn-b.example.com", true, 220L),
        )

        val hq = FastStartPicker.pickFastestStream(
            streams = listOf(compact, uhd),
            mode = PlaybackMode.HIGHEST_QUALITY,
            probeResults = probes,
        )
        val ds = FastStartPicker.pickFastestStream(
            streams = listOf(compact, uhd),
            mode = PlaybackMode.DATA_SAVER,
            probeResults = probes,
        )

        assertEquals(uhd.playableUrl, hq?.stream?.playableUrl)
        assertEquals(compact.playableUrl, ds?.stream?.playableUrl)
    }

    @Test
    fun `probeTopCandidates caches host result and marks timed out probe dead`() = runBlocking {
        val fast = stream("https://fast-one.example.com/v.mp4")
        val stalled = stream("https://stalled.example.com/v.mp4")
        var fastCalls = 0

        val firstPass = FastStartPicker.probeTopCandidates(
            streams = listOf(fast, stalled),
            timeoutMs = 80L,
            nowMs = 1_000L,
        ) { st ->
            if (st.playableUrl.contains("fast-one")) {
                fastCalls++
                StreamProbeResult(st.playableUrl, "fast-one.example.com", alive = true, ttfbMs = 45L)
            } else {
                delay(600L)
                StreamProbeResult(st.playableUrl, "stalled.example.com", alive = true, ttfbMs = 600L)
            }
        }

        assertEquals(1, fastCalls)
        assertTrue(firstPass[fast.playableUrl]?.alive == true)
        assertFalse(firstPass[stalled.playableUrl]?.alive == true)

        val secondPass = FastStartPicker.probeTopCandidates(
            streams = listOf(fast),
            timeoutMs = 80L,
            nowMs = 2_000L,
        ) { st ->
            fastCalls++
            StreamProbeResult(st.playableUrl, "fast-one.example.com", alive = true, ttfbMs = 99L)
        }

        // Cached within 10-min TTL: probeFn not invoked again
        assertEquals(1, fastCalls)
        assertEquals(45L, secondPass[fast.playableUrl]?.ttfbMs)
    }

    @Test
    fun `learned host median ttff persists and influences ranking`() {
        HostLatencyTracker.recordTtff("fast-learned.example.com", 90L)
        HostLatencyTracker.recordTtff("fast-learned.example.com", 110L)
        HostLatencyTracker.recordTtff("slow-learned.example.com", 1400L)

        val snapshot = HostLatencyTracker.exportMedians()
        HostLatencyTracker.clear()
        HostLatencyTracker.loadPersistedMedians(snapshot)

        assertEquals(110L, HostLatencyTracker.medianTtffMs("fast-learned.example.com"))

        val sSlow = stream("https://slow-learned.example.com/movie.mp4", sizeBadge = "1.5 GB")
        val sFast = stream("https://fast-learned.example.com/movie.mp4", sizeBadge = "2.1 GB")
        val ranked = FastStartPicker.rankCandidates(
            streams = listOf(sSlow, sFast),
            mode = PlaybackMode.FAST_START,
        )

        assertEquals(sFast.playableUrl, ranked.first().stream.playableUrl)
        assertEquals(110L, ranked.first().effectiveLatencyMs)
    }
}
