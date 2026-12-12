package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.model.AzNudeVideoClip
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AzNudeDownloadResolverTest {

    private fun clip(id: String, title: String = "Clip $id"): AzNudeVideoClip =
        AzNudeVideoClip(
            id = id,
            title = title,
            pageUrl = "https://www.aznude.com/view/celeb/$id.html",
        )

    private fun videoStream(
        url: String,
        quality: String = "1080p",
        isHls: Boolean = false,
        addonId: String = "aznude",
    ): ResolvedStream = ResolvedStream(
        playableUrl = url,
        rawUrl = url,
        serverLabel = if (isHls) "HLS" else "MP4",
        addonLabel = "AzNude",
        addonId = addonId,
        qualityBadge = quality,
        isHls = isHls,
        isDirect = !isHls,
        isPlayable = true,
        isDownloadable = !isHls,
    )

    @Test
    fun `unresolved clip returns exact page error and stays non downloadable`() {
        val plan = AzNudeBatchPlanner.buildClipPlan(
            clip = clip("1"),
            resolvedStreams = emptyList(),
        )

        assertFalse(plan.isDownloadable)
        assertFalse(plan.isHlsOnly)
        assertNull(plan.chosenStream)
        assertEquals("No HD stream available", plan.statusNote)
    }

    @Test
    fun `hls only clip marks HLS to MP4 and allows download`() {
        val hlsOnly = videoStream(
            url = "https://cdn.aznude.com/stream/hd-master.m3u8",
            quality = "1080p",
            isHls = true,
        )

        val plan = AzNudeBatchPlanner.buildClipPlan(
            clip = clip("2"),
            resolvedStreams = listOf(hlsOnly),
        )

        assertFalse(plan.isDownloadable)
        assertFalse(plan.isHlsOnly)
        assertNull(plan.chosenStream)
        assertEquals("No HD stream available", plan.statusNote)
    }

    @Test
    fun `clip with both hls and direct mp4 selects direct mp4`() {
        val hls = videoStream("https://cdn.aznude.com/c3/hd-index.m3u8", "1080p", isHls = true)
        val mp4 = videoStream("https://cdn1.aznude.com/c3/video_hd.mp4", "1080p", isHls = false)

        val plan = AzNudeBatchPlanner.buildClipPlan(
            clip = clip("3"),
            resolvedStreams = listOf(hls, mp4),
        )

        assertTrue(plan.isDownloadable)
        assertFalse(plan.isHlsOnly)
        assertEquals(mp4.playableUrl, plan.chosenStream?.playableUrl)
    }

    @Test
    fun `changing source on one clip automatically follows same family across siblings`() {
        val c1 = clip("1")
        val c2 = clip("2")
        val c3 = clip("3")

        val c1HostA = videoStream("https://cdn-a.example.com/c1_hd_720.mp4", "720p")
        val c1HostB = videoStream("https://cdn-b.example.com/c1_hd_1080.mp4", "1080p")
        val c2HostA = videoStream("https://cdn-a.example.com/c2_hd_720.mp4", "720p")
        val c2HostB = videoStream("https://cdn-b.example.com/c2_hd_1080.mp4", "1080p")
        val c3Other = videoStream("https://cdn-c.example.com/c3_hd_720.mp4", "720p")

        val initialPlans = listOf(
            AzNudeBatchPlanner.buildClipPlan(c1, listOf(c1HostA, c1HostB), preferredQuality = "1080p"),
            AzNudeBatchPlanner.buildClipPlan(c2, listOf(c2HostA, c2HostB), preferredQuality = "1080p"),
            AzNudeBatchPlanner.buildClipPlan(c3, listOf(c3Other), preferredQuality = "1080p"),
        )

        val updated = AzNudeBatchPlanner.applySourceFollowing(
            plans = initialPlans,
            changedClipPageUrl = c1.pageUrl,
            selectedStream = c1HostA,
        )

        assertEquals(c1HostA.playableUrl, updated[0].chosenStream?.playableUrl)
        assertEquals(c2HostA.playableUrl, updated[1].chosenStream?.playableUrl)
        assertTrue(updated[1].statusNote.startsWith("Following"))
        assertEquals(c3Other.playableUrl, updated[2].chosenStream?.playableUrl)
        assertTrue(updated[2].statusNote.startsWith("Different source"))
    }

    @Test
    fun `1080p label without an HD-marked direct file is rejected`() {
        val mislabeled = videoStream("https://cdn.aznude.com/video_1080p.mp4", "1080p")
        val directHd = videoStream("https://cdn.aznude.com/video_hd.mp4", "700p")

        assertFalse(AzNudeBatchPlanner.isAzNudeHdQuality(mislabeled))
        assertTrue(AzNudeBatchPlanner.isAzNudeHdQuality(directHd))
        assertEquals(listOf(directHd), AzNudeBatchPlanner.filterHdOnlyStreams(listOf(mislabeled, directHd)))
    }
}
