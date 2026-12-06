package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.model.Episode
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchPlannerTest {

    private fun fakeStream(
        url: String,
        quality: String = "1080p",
        sizeBadge: String? = null,
        detailsLine: String = "",
        languageLabel: String = "English",
        audioLangs: List<String> = listOf("English"),
        isDual: Boolean = false,
        isDownloadable: Boolean = true,
        isEmbed: Boolean = false,
        isHls: Boolean = false,
    ): ResolvedStream = ResolvedStream(
        playableUrl = url,
        rawUrl = url,
        serverLabel = "Direct",
        addonLabel = "Torrentio",
        addonId = "torrentio",
        qualityBadge = quality,
        sizeBadge = sizeBadge,
        languageLabel = languageLabel,
        audioLangs = audioLangs,
        isDualAudio = isDual,
        detailsLine = detailsLine,
        isPlayable = true,
        isDownloadable = isDownloadable,
        isEmbed = isEmbed,
        isHls = isHls,
    )

    @Test
    fun `size range filtering accepts in-range, flags out-of-range flexible, and skips strict out-of-range`() {
        val ep = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "Pilot")
        val tooSmall = fakeStream("https://cdn.example.com/small.mp4", sizeBadge = "500 MB", detailsLine = "Show.S01E01.1080p")
        val inRange = fakeStream("https://cdn.example.com/ideal.mp4", sizeBadge = "1.2 GB", detailsLine = "Show.S01E01.1080p")
        val tooBig = fakeStream("https://cdn.example.com/huge.mp4", sizeBadge = "8 GB", detailsLine = "Show.S01E01.1080p")

        val range = BatchPlanner.SizeRange(minGb = 0.7, maxGb = 3.0)

        // Flexible mode (strictSize = false): huge.mp4 is picked as out-of-range fallback
        val planFlexible = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(tooSmall, inRange, tooBig)),
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = range,
            strictSize = false,
        )

        assertEquals(1, planFlexible.items.size)
        assertEquals(EpisodePlanStatus.READY, planFlexible.items[0].status)
        assertEquals(inRange.playableUrl, planFlexible.items[0].chosenStream?.playableUrl)

        // Only tooSmall and tooBig available -> ideal inRange absent
        val planOutOnly = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(tooSmall, tooBig)),
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = range,
            strictSize = false,
        )
        assertEquals(EpisodePlanStatus.OUT_OF_RANGE_FLEXIBLE, planOutOnly.items[0].status)
        assertNotNull(planOutOnly.items[0].chosenStream)

        // Strict size ON + only tooBig available -> skipped
        val planStrict = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(tooBig)),
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = range,
            strictSize = true,
        )
        assertEquals(EpisodePlanStatus.SKIPPED_STRICT_RANGE, planStrict.items[0].status)
        assertNull(planStrict.items[0].chosenStream)
    }

    @Test
    fun `in-range winner picks closest to middle and respects release group consistency`() {
        val ep1 = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "E1")
        val ep2 = Episode(id = "ep2", episodeNumber = 2, seasonNumber = 1, name = "E2")

        val s1A = fakeStream("https://cdn.example.com/1a.mp4", sizeBadge = "1.0 GB", detailsLine = "Show.S01E01.1080p [PSA]")
        val s1B = fakeStream("https://cdn.example.com/1b.mp4", sizeBadge = "1.8 GB", detailsLine = "Show.S01E01.1080p [PSA]") // closer to 1.85 middle of 0.7-3.0
        val s2A = fakeStream("https://cdn.example.com/2a.mp4", sizeBadge = "1.8 GB", detailsLine = "Show.S01E02.1080p [PSA]")

        val streams = mapOf(
            "ep1" to listOf(s1A, s1B),
            "ep2" to listOf(s2A),
        )

        val plan = BatchPlanner.planBatch(
            episodes = listOf(ep1, ep2),
            streamsByEpisodeId = streams,
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = BatchPlanner.SizeRange(0.7, 3.0),
            strictSize = false,
        )

        assertEquals(2, plan.items.size)
        assertEquals(s1B.playableUrl, plan.items[0].chosenStream?.playableUrl)
        assertEquals(s2A.playableUrl, plan.items[1].chosenStream?.playableUrl)
    }

    @Test
    fun `unknown size allowed but ranked below known in-range size`() {
        val ep = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "E1")
        val unknownSize = fakeStream("https://cdn.example.com/unknown.mp4", sizeBadge = null, detailsLine = "Show.S01E01.1080p")
        val knownInRange = fakeStream("https://cdn.example.com/known.mp4", sizeBadge = "1.5 GB", detailsLine = "Show.S01E01.1080p")

        val plan = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(unknownSize, knownInRange)),
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = BatchPlanner.SizeRange(0.7, 3.0),
            strictSize = false,
        )

        assertEquals(knownInRange.playableUrl, plan.items[0].chosenStream?.playableUrl)
    }

    @Test
    fun `language filtering works correctly for Both Hindi and English`() {
        val ep = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "E1")
        val engStream = fakeStream("https://cdn.example.com/eng.mp4", sizeBadge = "1.0 GB", detailsLine = "Show.Eng", audioLangs = listOf("English"), languageLabel = "English")
        val dualStream = fakeStream("https://cdn.example.com/dual.mp4", sizeBadge = "1.2 GB", detailsLine = "Show.Dual", audioLangs = listOf("Hindi", "English"), isDual = true, languageLabel = "Hindi, English")

        val planDual = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(engStream, dualStream)),
            targetQuality = "1080p",
            targetLanguage = "Both",
            sizeRange = BatchPlanner.SizeRange(0.7, 3.0),
            strictSize = false,
        )
        assertEquals(dualStream.playableUrl, planDual.items[0].chosenStream?.playableUrl)
    }

    @Test
    fun `CAM and hardsub streams are rejected unless nothing else exists`() {
        val ep = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "E1")
        val camStream = fakeStream("https://cdn.example.com/cam.mp4", sizeBadge = "1.1 GB", detailsLine = "Show.S01E01.HDCAM.HardSub")
        val webStream = fakeStream("https://cdn.example.com/web.mp4", sizeBadge = "1.2 GB", detailsLine = "Show.S01E01.1080p.WEB-DL")

        val planWithClean = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(camStream, webStream)),
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = BatchPlanner.SizeRange(0.7, 3.0),
            strictSize = false,
        )
        assertEquals(webStream.playableUrl, planWithClean.items[0].chosenStream?.playableUrl)

        val planOnlyCam = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(camStream)),
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = BatchPlanner.SizeRange(0.7, 3.0),
            strictSize = false,
        )
        assertNotNull(planOnlyCam.items[0].chosenStream)
        assertEquals(camStream.playableUrl, planOnlyCam.items[0].chosenStream?.playableUrl)
    }

    @Test
    fun `empty or embed only episodes produce visible reasons not silence`() {
        val ep = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "E1")
        val embedStream = fakeStream("https://embed.example.com/v/1", sizeBadge = "1.0 GB", detailsLine = "Embed", isEmbed = true, isDownloadable = false)

        val plan = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(embedStream)),
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = BatchPlanner.SizeRange(0.7, 3.0),
            strictSize = false,
        )

        assertEquals(EpisodePlanStatus.NO_DOWNLOADABLE_SOURCE, plan.items[0].status)
        assertTrue(plan.items[0].reason.contains("No downloadable", ignoreCase = true))
    }
}
