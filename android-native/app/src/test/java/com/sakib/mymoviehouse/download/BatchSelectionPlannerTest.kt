package com.sakib.mymoviehouse.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchSelectionPlannerTest {

    private val giB = 1024L * 1024L * 1024L
    private val miB = 1024L * 1024L

    private fun cand(
        id: String,
        qualityLabel: String = "1080p",
        sizeBytes: Long = 1500L * miB,
        details: String = "Show.S01E01.1080p.WEB-DL.x264-GROUPA",
        serverLabel: String = "StreamServer",
        languageLabel: String = "English",
        audioLangs: List<String> = listOf("English"),
        isDual: Boolean = false,
        isDubbed: Boolean = false,
        bingeGroup: String? = null,
        releaseGroup: String? = null,
        addonId: String = "addon-1",
        addonOrderIndex: Int = 0,
        isDirect: Boolean = true,
        isDownloadable: Boolean = true,
        isEmbed: Boolean = false,
        isHls: Boolean = false,
        url: String = "https://cdn.example.com/$id.mkv",
    ): BatchSelectionPlanner.CandidateSource {
        return BatchSelectionPlanner.CandidateSource(
            id = id,
            url = url,
            serverLabel = serverLabel,
            qualityLabel = qualityLabel,
            detailsText = details,
            sizeBytes = sizeBytes,
            languageLabel = languageLabel,
            audioLangs = audioLangs,
            isDualAudio = isDual,
            isMultiAudio = isDual,
            isDubbed = isDubbed,
            bingeGroup = bingeGroup,
            releaseGroup = releaseGroup,
            addonId = addonId,
            addonOrderIndex = addonOrderIndex,
            isDirect = isDirect,
            isPlayable = true,
            isDownloadable = isDownloadable,
            isEmbed = isEmbed,
            isHls = isHls,
        )
    }

    private fun ep(
        num: Int,
        candidates: List<BatchSelectionPlanner.CandidateSource>,
        fetchState: String = "LOADED",
        fetchError: String? = null,
    ): BatchSelectionPlanner.EpisodeInput {
        return BatchSelectionPlanner.EpisodeInput(
            episodeId = "tt999:1:$num",
            seasonNumber = 1,
            episodeNumber = num,
            title = "Episode $num",
            candidates = candidates,
            fetchState = fetchState,
            fetchError = fetchError,
        )
    }

    @Test
    fun `range 0_7 to 3 GB picks 1_2 GB over 0_5 GB and 8 GB`() {
        val cSmall = cand("small", sizeBytes = (0.5 * giB).toLong(), details = "S01E01.1080p.WEB-DL")
        val cIn = cand("inrange", sizeBytes = (1.2 * giB).toLong(), details = "S01E01.1080p.WEB-DL")
        val cHuge = cand("huge", sizeBytes = (8.0 * giB).toLong(), details = "S01E01.1080p.WEB-DL")

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(cSmall, cIn, cHuge))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = (0.7 * 1024).toInt(),
                maxSizeMb = 3 * 1024,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )

        assertEquals(1, res.enqueuedCount)
        assertEquals("inrange", res.choices.first().chosen?.id)
        assertFalse(res.choices.first().outsideRange)
    }

    @Test
    fun `middle of range tie break picks candidate closer to midpoint`() {
        // Range 1.0 GB - 3.0 GB -> midpoint is 2.0 GB
        val nearEdge = cand("edge", sizeBytes = (1.05 * giB).toLong(), details = "S01E01.1080p.WEB-DL")
        val nearMid = cand("mid", sizeBytes = (1.95 * giB).toLong(), details = "S01E01.1080p.WEB-DL")

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(nearEdge, nearMid))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 1024,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )

        assertEquals("mid", res.choices.first().chosen?.id)
    }

    @Test
    fun `BluRay beats WEB-DL inside size range`() {
        val webDl = cand("webdl", sizeBytes = (1.8 * giB).toLong(), details = "S01E01.1080p.WEB-DL.H264")
        val bluRay = cand("bluray", sizeBytes = (1.8 * giB).toLong(), details = "S01E01.1080p.BluRay.x264")

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(webDl, bluRay))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )

        assertEquals("bluray", res.choices.first().chosen?.id)
        assertEquals("BluRay", res.choices.first().sourceType)
    }

    @Test
    fun `unknown size allowed but ranked lower than known in-range source`() {
        val unknown = cand("unk", sizeBytes = 0L, details = "S01E01.1080p.BluRay")
        val known = cand("known", sizeBytes = (1.4 * giB).toLong(), details = "S01E01.1080p.WEB-DL")

        val resKnownVsUnk = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(unknown, known))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )
        assertEquals("known", resKnownVsUnk.choices.first().chosen?.id)

        val resUnkOnly = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(unknown))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )
        assertEquals("unk", resUnkOnly.choices.first().chosen?.id)
        assertTrue(resUnkOnly.choices.first().unknownSize)
    }

    @Test
    fun `strict ON skips episode outside range with reason while other episodes still enqueue`() {
        val ep1BadSize = ep(1, listOf(cand("e1_huge", sizeBytes = (7.5 * giB).toLong())))
        val ep2GoodSize = ep(2, listOf(cand("e2_ok", sizeBytes = (1.4 * giB).toLong(), details = "S01E02.1080p.WEB-DL")))

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep1BadSize, ep2GoodSize),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = true,
                freeSpaceBytes = 50L * giB,
            )
        )

        assertEquals(1, res.enqueuedCount)
        assertEquals(1, res.skippedCount)
        assertNull(res.choices[0].chosen)
        assertNotNull(res.choices[0].skipReason)
        assertTrue(res.choices[0].skipReason!!.contains("Outside size range", ignoreCase = true))
        assertTrue(res.choices[0].skipReason!!.contains("strict", ignoreCase = true))
        assertEquals("e2_ok", res.choices[1].chosen?.id)
    }

    @Test
    fun `language selection honors Both, Hindi, and English`() {
        val cEng = cand("eng", languageLabel = "English", audioLangs = listOf("English"))
        val cHin = cand("hin", languageLabel = "Hindi", audioLangs = listOf("Hindi"), isDubbed = true)
        val cDual = cand("dual", languageLabel = "Dual Audio", audioLangs = listOf("Hindi", "English"), isDual = true)

        val hindiRes = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(cEng, cHin))),
                selectedQuality = "1080p",
                targetLanguage = "Hindi",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )
        assertEquals("hin", hindiRes.choices.first().chosen?.id)

        val engRes = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(cHin, cEng))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )
        assertEquals("eng", engRes.choices.first().chosen?.id)

        val bothRes = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(cHin, cDual))),
                selectedQuality = "1080p",
                targetLanguage = "Both",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )
        assertEquals("dual", bothRes.choices.first().chosen?.id)
    }

    @Test
    fun `CAM and hardcoded subs rejected unless nothing else exists`() {
        val cam = cand("cam", sizeBytes = (1.5 * giB).toLong(), details = "S01E01.1080p.HDCAM")
        val hardSub = cand("hc", sizeBytes = (1.5 * giB).toLong(), details = "S01E01.1080p.WEBRip.HARDSUB")
        val clean = cand("clean", sizeBytes = (1.4 * giB).toLong(), details = "S01E01.1080p.WEBRip")

        val pickedClean = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(cam, hardSub, clean))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )
        assertEquals("clean", pickedClean.choices.first().chosen?.id)

        val fallbackOnlyDirty = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(cam, hardSub))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )
        assertNotNull(fallbackOnlyDirty.choices.first().chosen)
    }

    @Test
    fun `one family per season picks consistent bingeGroup and flags different source`() {
        val e1A = cand("e1_a", bingeGroup = "FamAlpha", details = "S01E01.1080p.WEB-DL-FamAlpha")
        val e1B = cand("e1_b", bingeGroup = "FamBeta", details = "S01E01.1080p.BluRay-FamBeta")
        val e2A = cand("e2_a", bingeGroup = "FamAlpha", details = "S01E02.1080p.WEB-DL-FamAlpha")
        val e3Other = cand("e3_other", bingeGroup = "FamGamma", details = "S01E03.1080p.WEB-DL-FamGamma")

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(
                    ep(1, listOf(e1A, e1B)),
                    ep(2, listOf(e2A)),
                    ep(3, listOf(e3Other)),
                ),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )

        assertEquals("FamAlpha", res.dominantFamily)
        assertEquals("e1_a", res.choices[0].chosen?.id)
        assertFalse(res.choices[0].differentSource)
        assertEquals("e2_a", res.choices[1].chosen?.id)
        assertFalse(res.choices[1].differentSource)
        assertEquals("e3_other", res.choices[2].chosen?.id)
        assertTrue(res.choices[2].differentSource)
        assertTrue(res.choices[2].whyPicked.contains("different source", ignoreCase = true))
    }

    @Test
    fun `wrong quality never replaced silently and nextBestQuality is suggested`() {
        val only720p = cand("e1_720", qualityLabel = "720p", details = "S01E01.720p.WEB-DL", sizeBytes = (900L * miB))

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(only720p))),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
            )
        )

        assertEquals(0, res.enqueuedCount)
        assertEquals(1, res.skippedCount)
        assertNull(res.choices.first().chosen)
        assertTrue(res.choices.first().skipReason?.contains("No 1080p source", ignoreCase = true) == true)
        assertEquals("720p", res.nextBestQuality)
    }

    @Test
    fun `total exceeding free space is reported clearly`() {
        val ep1 = ep(1, listOf(cand("e1", sizeBytes = 4L * giB)))
        val ep2 = ep(2, listOf(cand("e2", sizeBytes = 4L * giB)))

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep1, ep2),
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 6 * 1024,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 5L * giB,
            )
        )

        assertTrue(res.insufficientSpace)
        assertNotNull(res.spaceWarning)
        assertTrue(res.spaceWarning!!.contains("Not enough free space", ignoreCase = true))
    }

    @Test
    fun `ten episodes with three slow or empty finish either chosen or skipped with reason`() {
        val episodes = (1..10).map { idx ->
            when (idx) {
                2 -> ep(idx, emptyList(), fetchState = "WAITING_SLOW", fetchError = "waiting for slow addons")
                5 -> ep(idx, emptyList(), fetchState = "TIMEOUT", fetchError = "Timed out (25s)")
                8 -> ep(
                    idx,
                    listOf(cand("e8_hls", url = "https://cdn.example.com/stream.m3u8", isHls = true, isDownloadable = false)),
                    fetchState = "WAITING_SLOW",
                )
                else -> ep(idx, listOf(cand("e${idx}_ok", sizeBytes = (1.3 * giB).toLong(), details = "S01E0$idx.1080p.WEB-DL")))
            }
        }

        val res = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = episodes,
                selectedQuality = "1080p",
                targetLanguage = "English",
                minSizeMb = 700,
                maxSizeMb = 3072,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 80L * giB,
            )
        )

        assertEquals(10, res.choices.size)
        assertEquals(7, res.enqueuedCount)
        assertEquals(3, res.skippedCount)
        assertTrue(res.choices.all { it.chosen != null || !it.skipReason.isNullOrBlank() })
        assertTrue(res.choices[7].skipReason!!.contains("embed/HLS", ignoreCase = true))
    }

    @Test
    fun `small 1_9 GB 4K stream is flagged as labelled 4K maybe not real 4K and ranked below real 4K`() {
        val fake4k = cand(
            id = "fake4k",
            qualityLabel = "4K",
            sizeBytes = (1.9 * giB).toLong(),
            details = "Dark.S01E01.2160p.WEB-DL",
        )
        val real4k = cand(
            id = "real4k",
            qualityLabel = "4K",
            sizeBytes = (5.2 * giB).toLong(),
            details = "Dark.S01E01.2160p.BluRay",
        )

        val flaggedOnly = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(fake4k))),
                selectedQuality = "4K",
                targetLanguage = "English",
                minSizeMb = 1000,
                maxSizeMb = 8192,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
                isSeries = true,
            )
        )
        val fakeChoice = flaggedOnly.choices.first()
        assertTrue(fakeChoice.labelledButTooSmall)
        assertTrue(fakeChoice.qualityWarning?.contains("labelled 4K, only 1.9 GB - maybe not real 4K") == true)

        val bothRes = BatchSelectionPlanner.plan(
            BatchSelectionPlanner.SelectionInput(
                episodes = listOf(ep(1, listOf(fake4k, real4k))),
                selectedQuality = "4K",
                targetLanguage = "English",
                minSizeMb = 1000,
                maxSizeMb = 8192,
                limitSize = true,
                strictSize = false,
                freeSpaceBytes = 50L * giB,
                isSeries = true,
            )
        )
        assertEquals("real4k", bothRes.choices.first().chosen?.id)
        assertFalse(bothRes.choices.first().labelledButTooSmall)
    }

    @Test
    fun `stop service policy does not stop while queued DB items remain`() {
        // One download paused/cancelled -> activeDownloadCount == 0, queue loop idle, but 3 QUEUED rows remain in DB
        assertFalse(
            DownloadServiceStopPolicy.shouldStopService(
                isQueueProcessing = false,
                activeDownloadCount = 0,
                pendingDbCount = 3,
            )
        )
        // Still processing queue
        assertFalse(
            DownloadServiceStopPolicy.shouldStopService(
                isQueueProcessing = true,
                activeDownloadCount = 0,
                pendingDbCount = 0,
            )
        )
        // Active engine still running
        assertFalse(
            DownloadServiceStopPolicy.shouldStopService(
                isQueueProcessing = false,
                activeDownloadCount = 1,
                pendingDbCount = 0,
            )
        )
        // Only stops when queue idle, zero active engines, zero pending DB rows
        assertTrue(
            DownloadServiceStopPolicy.shouldStopService(
                isQueueProcessing = false,
                activeDownloadCount = 0,
                pendingDbCount = 0,
            )
        )
    }
}
