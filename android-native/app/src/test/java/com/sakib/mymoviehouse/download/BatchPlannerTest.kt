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

    @Test
    fun `ten episode batch keeps every episode planned including non-matching families and late fetched`() {
        val episodes = (1..10).map { Episode(id = "ep$it", episodeNumber = it, seasonNumber = 1, name = "E$it") }
        val streamsByEp = linkedMapOf<String, List<ResolvedStream>>()
        // First 3 share [PSA], remaining 7 have [FLUX] / [YTS] - NONE may be dropped!
        episodes.forEach { ep ->
            val group = if (ep.episodeNumber <= 3) "[PSA]" else "[OTHER${ep.episodeNumber}]"
            streamsByEp[ep.id] = listOf(
                fakeStream(
                    url = "https://cdn.example.com/e${ep.episodeNumber}.mp4",
                    sizeBadge = "1.5 GB",
                    detailsLine = "Dark.S01E${ep.episodeNumber}.1080p $group",
                )
            )
        }

        val plan = BatchPlanner.planBatch(
            episodes = episodes,
            streamsByEpisodeId = streamsByEp,
            targetQuality = "1080p",
            targetLanguage = "English",
            sizeRange = BatchPlanner.SizeRange(0.7, 3.0),
            strictSize = false,
        )

        assertEquals(10, plan.items.size)
        assertTrue(plan.items.all { it.chosenStream != null })
        assertTrue(plan.items.drop(3).all { it.sourceFamilyNote == "different source" })
    }

    @Test
    fun `1_9 GB fake 4K stream is rejected when real 4K exists and warned if sole fallback`() {
        val ep = Episode(id = "ep1", episodeNumber = 1, seasonNumber = 1, name = "Secrets")
        val fake4k = fakeStream(
            url = "https://cdn.example.com/dark_s1e1_fake4k.mp4",
            quality = "4K",
            sizeBadge = "1.94 GB",
            detailsLine = "Dark 4K UHD",
        )
        val real4k = fakeStream(
            url = "https://cdn.example.com/dark_s1e1_2160p.mp4",
            quality = "4K",
            sizeBadge = "4.80 GB",
            detailsLine = "Dark.S01E01.2160p.WEB-DL",
        )

        val range4k = BatchPlanner.SizeRange(2.0, 8.0)
        val withReal = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(fake4k, real4k)),
            targetQuality = "4K",
            targetLanguage = "English",
            sizeRange = range4k,
            strictSize = false,
        )
        assertEquals(real4k.playableUrl, withReal.items[0].chosenStream?.playableUrl)
        assertEquals(EpisodePlanStatus.READY, withReal.items[0].status)

        val onlyFake = BatchPlanner.planBatch(
            episodes = listOf(ep),
            streamsByEpisodeId = mapOf("ep1" to listOf(fake4k)),
            targetQuality = "4K",
            targetLanguage = "English",
            sizeRange = range4k,
            strictSize = false,
        )
        assertNotNull(onlyFake.items[0].chosenStream)
        assertTrue(onlyFake.items[0].qualityWarning?.contains("maybe not real 4K", ignoreCase = true) == true)
    }

    @Test
    fun `planSingleItem shares identical size-range and truth rules for movie and single episode`() {
        val fake4k = fakeStream(
            url = "https://cdn.example.com/movie_fake4k.mp4",
            quality = "4K",
            sizeBadge = "1.9 GB",
            detailsLine = "Movie 4K",
        )
        val real1080 = fakeStream(
            url = "https://cdn.example.com/movie_1080.mp4",
            quality = "1080p",
            sizeBadge = "2.5 GB",
            detailsLine = "Movie.1080p.WEB-DL",
        )
        val spec = SizeRangeReducer.autoRangeForQuality("4K", isSeries = false)
        val moviePlan = BatchPlanner.planSingleItem(
            title = "Movie",
            streams = listOf(fake4k, real1080),
            targetQuality = "4K",
            targetLanguage = "English",
            sizeRangeSpec = spec,
            isSeries = false,
        )
        assertNotNull(moviePlan.chosenStream)
        assertEquals(real1080.playableUrl, moviePlan.chosenStream?.playableUrl)
    }
}
