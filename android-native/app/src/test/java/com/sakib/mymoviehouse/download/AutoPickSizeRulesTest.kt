package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPickSizeRulesTest {

    private fun fakeStream(
        url: String,
        quality: String = "1080p",
        sizeBadge: String? = null,
        detailsLine: String = "",
        serverLabel: String = "Direct",
        addonId: String = "torrentio",
        languageLabel: String = "English",
        audioLangs: List<String> = listOf("English"),
        isDual: Boolean = false,
    ): ResolvedStream = ResolvedStream(
        playableUrl = url,
        rawUrl = url,
        serverLabel = serverLabel,
        addonLabel = addonId,
        addonId = addonId,
        qualityBadge = quality,
        sizeBadge = sizeBadge,
        languageLabel = languageLabel,
        audioLangs = audioLangs,
        isDualAudio = isDual,
        detailsLine = detailsLine,
        isPlayable = true,
        isDownloadable = true,
        isDirect = true,
    )

    @Test
    fun `movie 1080p picks healthy 2_2 GB source over 50 GB remux and 40 MB fake`() {
        val fakeSample = fakeStream(
            url = "https://cdn.example.com/sample.mp4",
            sizeBadge = "20 MB",
            detailsLine = "Movie.1080p.Sample",
        )
        val bloatedRemux = fakeStream(
            url = "https://cdn.example.com/remux.mkv",
            sizeBadge = "52 GB",
            detailsLine = "Movie.1080p.REMUX",
        )
        val idealMovie = fakeStream(
            url = "https://cdn.example.com/ideal.mp4",
            sizeBadge = "2.20 GB",
            detailsLine = "Movie.1080p.WEB-DL",
        )

        val picked = DownloadEngine.pickBestSourceDetailed(
            streams = listOf(fakeSample, bloatedRemux, idealMovie),
            targetQuality = "1080p",
            targetLanguage = "English",
            isSeries = false,
        )

        assertNotNull(picked)
        assertEquals(idealMovie.playableUrl, picked?.stream?.playableUrl)
        assertFalse(picked!!.isDirtyFallback)
        assertTrue(picked.reason.contains("ideal movie range", ignoreCase = true))
    }

    @Test
    fun `episode 1080p picks 550 MB episode over 4_5 GB bloated pack`() {
        val oversizedPack = fakeStream(
            url = "https://cdn.example.com/ep_huge.mkv",
            sizeBadge = "4.50 GB",
            detailsLine = "Show.S01E01.1080p",
        )
        val idealEp = fakeStream(
            url = "https://cdn.example.com/ep_ideal.mkv",
            sizeBadge = "550 MB",
            detailsLine = "Show.S01E01.1080p",
        )

        val picked = DownloadEngine.pickBestSourceDetailed(
            streams = listOf(oversizedPack, idealEp),
            targetQuality = "1080p",
            targetLanguage = "English",
            isSeries = true,
        )

        assertNotNull(picked)
        assertEquals(idealEp.playableUrl, picked?.stream?.playableUrl)
        assertTrue(picked!!.reason.contains("ideal episode range", ignoreCase = true))
    }

    @Test
    fun `rejects CAM TS HardSub when clean source exists and falls back cleanly if none exist`() {
        val camPrint = fakeStream(
            url = "https://cdn.example.com/movie.hdcam.mp4",
            quality = "1080p",
            sizeBadge = "2.1 GB",
            detailsLine = "Movie.2025.HDCAM.HardSub.x264",
        )
        val clean720 = fakeStream(
            url = "https://cdn.example.com/movie.720p.webdl.mp4",
            quality = "720p",
            sizeBadge = "1.1 GB",
            detailsLine = "Movie.2025.720p.WEB-DL",
        )

        val pickedWithClean = DownloadEngine.pickBestSourceDetailed(
            streams = listOf(camPrint, clean720),
            targetQuality = "1080p",
            targetLanguage = "English",
            isSeries = false,
        )
        assertNotNull(pickedWithClean)
        assertEquals(clean720.playableUrl, pickedWithClean?.stream?.playableUrl)
        assertFalse(pickedWithClean!!.isDirtyFallback)

        val pickedOnlyDirty = DownloadEngine.pickBestSourceDetailed(
            streams = listOf(camPrint),
            targetQuality = "1080p",
            targetLanguage = "English",
            isSeries = false,
        )
        assertNotNull(pickedOnlyDirty)
        assertEquals(camPrint.playableUrl, pickedOnlyDirty?.stream?.playableUrl)
        assertTrue(pickedOnlyDirty!!.isDirtyFallback)
        assertTrue(pickedOnlyDirty.reason.contains("CAM/HardSub fallback", ignoreCase = true))
    }

    @Test
    fun `extracts size from detailsLine regex when sizeBadge is absent`() {
        val stream = fakeStream(
            url = "https://cdn.example.com/video.mkv",
            sizeBadge = null,
            detailsLine = "Film.2024.1080p.WEB-DL • 1.85 GB • ~4.2 Mbps",
        )
        val extracted = DownloadEngine.extractStreamSizeBytes(stream)
        assertTrue("Expected ~1.85 GB in bytes, got $extracted", extracted in 1_900_000_000L..2_100_000_000L)
    }

    @Test
    fun `pickSeasonConsistentSources prefers matching release group across episodes`() {
        val ep1 = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "Pilot")
        val ep2 = Episode(id = "ep2", episodeNumber = 2, seasonNumber = 1, name = "Chapter Two")
        val ep3 = Episode(id = "ep3", episodeNumber = 3, seasonNumber = 1, name = "Chapter Three")

        val streamsByEp = mapOf(
            "ep1" to listOf(
                fakeStream("https://cdn.example.com/e1-yts.mp4", sizeBadge = "750 MB", detailsLine = "Show.S01E01.1080p [PSA]"),
                fakeStream("https://cdn.example.com/e1-other.mp4", sizeBadge = "760 MB", detailsLine = "Show.S01E01.1080p [ONEHIT]"),
            ),
            "ep2" to listOf(
                fakeStream("https://cdn.example.com/e2-yts.mp4", sizeBadge = "740 MB", detailsLine = "Show.S01E02.1080p [PSA]"),
                fakeStream("https://cdn.example.com/e2-rand.mp4", sizeBadge = "745 MB", detailsLine = "Show.S01E02.1080p [RAND]"),
            ),
            "ep3" to listOf(
                fakeStream("https://cdn.example.com/e3-yts.mp4", sizeBadge = "730 MB", detailsLine = "Show.S01E03.1080p [PSA]"),
                fakeStream("https://cdn.example.com/e3-other.mp4", sizeBadge = "780 MB", detailsLine = "Show.S01E03.1080p [ALT]"),
            ),
        )

        val picked = DownloadEngine.pickSeasonConsistentSources(
            episodes = listOf(ep1, ep2, ep3),
            streamsByEpisodeId = streamsByEp,
            targetQuality = "1080p",
            targetLanguage = "English",
        )

        assertEquals(3, picked.size)
        assertEquals("PSA", picked["ep1"]?.releaseGroup)
        assertEquals("PSA", picked["ep2"]?.releaseGroup)
        assertEquals("PSA", picked["ep3"]?.releaseGroup)
    }

    @Test
    fun `movie 480p and 720p enforce 500 MB floor over smaller encodes`() {
        val window480 = DownloadEngine.targetSizeWindow("480p", isSeries = false)
        val window720 = DownloadEngine.targetSizeWindow("720p", isSeries = false)
        assertTrue(window480.minBytes >= DownloadEngine.MOVIE_LOWER_QUALITY_FLOOR_BYTES)
        assertTrue(window720.minBytes >= DownloadEngine.MOVIE_LOWER_QUALITY_FLOOR_BYTES)

        val tiny480 = fakeStream(
            url = "https://cdn.example.com/movie.480p.320mb.mp4",
            quality = "480p",
            sizeBadge = "320 MB",
            detailsLine = "Movie.2025.480p.WEBRip",
        )
        val healthy480 = fakeStream(
            url = "https://cdn.example.com/movie.480p.650mb.mp4",
            quality = "480p",
            sizeBadge = "650 MB",
            detailsLine = "Movie.2025.480p.WEB-DL",
        )

        val picked480 = DownloadEngine.pickBestSourceDetailed(
            streams = listOf(tiny480, healthy480),
            targetQuality = "480p",
            targetLanguage = "English",
            isSeries = false,
        )
        assertNotNull(picked480)
        assertEquals(healthy480.playableUrl, picked480?.stream?.playableUrl)

        val subFloor720 = fakeStream(
            url = "https://cdn.example.com/movie.720p.380mb.mp4",
            quality = "720p",
            sizeBadge = "380 MB",
            detailsLine = "Movie.2025.720p.WEBRip",
        )
        val healthy720 = fakeStream(
            url = "https://cdn.example.com/movie.720p.750mb.mp4",
            quality = "720p",
            sizeBadge = "750 MB",
            detailsLine = "Movie.2025.720p.WEB-DL",
        )
        val picked720 = DownloadEngine.pickBestSourceDetailed(
            streams = listOf(subFloor720, healthy720),
            targetQuality = "720p",
            targetLanguage = "English",
            isSeries = false,
        )
        assertNotNull(picked720)
        assertEquals(healthy720.playableUrl, picked720?.stream?.playableUrl)
    }

    @Test
    fun `quality truth flags 1_9 GB 4K stream and prefers real 4K in streaming auto-pick`() {
        val fake4k = fakeStream(
            url = "https://cdn.example.com/ep1_1.9gb.mp4",
            quality = "4K",
            sizeBadge = "1.94 GB",
            detailsLine = "Dark 4K",
        )
        val real4k = fakeStream(
            url = "https://cdn.example.com/ep1_real4k.mp4",
            quality = "4K",
            sizeBadge = "5.2 GB",
            detailsLine = "Dark.S01E01.2160p.WEB-DL",
        )

        val truthFake = SizeRangeReducer.inspectQualityTruth(fake4k, 2_083_059_138L, isSeries = true)
        assertTrue(truthFake.isSuspicious4KLabel)

        val picked = DownloadEngine.pickBestStreamingSource(
            streams = listOf(fake4k, real4k),
            targetQuality = "4K",
            targetLanguage = "English",
            isSeries = true,
            sizeRangeSpec = SizeRangeReducer.autoRangeForQuality("4K", isSeries = true),
        )
        assertNotNull(picked)
        assertEquals(real4k.playableUrl, picked?.stream?.playableUrl)
    }
}
