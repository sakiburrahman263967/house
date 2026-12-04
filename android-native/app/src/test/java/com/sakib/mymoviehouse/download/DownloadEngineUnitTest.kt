package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.ui.scalePresetToEqState
import com.sakib.mymoviehouse.ui.EQ_PRESETS
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadEngineUnitTest {

    @Test
    fun testPresetIntensityScalingProduction() {
        val vividPreset = EQ_PRESETS.first { it.id == "vivid" }
        val eqState = scalePresetToEqState(vividPreset, 100)
        assertEquals("vivid", eqState.presetId)
        assertEquals(145, eqState.saturationPct)
    }

    @Test
    fun testFilenameCleaningProduction() {
        val raw = "Avatar: The Way of Water (2022) [1080p].mkv"
        val cleaned = DownloadEngine.cleanFilename(raw)
        assertTrue(cleaned.startsWith("Avatar"))
        assertTrue(cleaned.endsWith(".mkv"))
    }

    @Test
    fun testAddonUrlNormalizationProduction() {
        val raw1 = "stremio://v3-cinemeta.strem.io/manifest.json"
        val normalized1 = LocalSourcesStore.normalizeManifestUrl(raw1)
        assertTrue(normalized1.startsWith("https://"))
        assertTrue(normalized1.endsWith("/manifest.json"))
    }

    @Test
    fun testComputeSegmentsProduction() {
        val segs = DownloadEngine.computeSegments(10_000L, 4)
        assertEquals(4, segs.size)
        assertEquals(0L, segs[0].startByte)
        assertEquals(2499L, segs[0].endByte)
        assertEquals(7500L, segs[3].startByte)
        assertEquals(9999L, segs[3].endByte)
    }

    @Test
    fun testWorkStealingSplitProduction() {
        val segs = mutableListOf(DownloadSegment(0, 0L, 10_000_000L, 0L))
        val newSeg = DownloadEngine.workStealingSplit(segs)
        assertTrue(newSeg != null)
        assertEquals(2, segs.size)
        assertEquals(5_000_000L, segs[0].endByte)
        assertEquals(5_000_001L, segs[1].startByte)
    }

    @Test
    fun testCatalogFilteringSearchRequiredProduction() {
        val catalog = Catalog(id = "search", type = "movie", extraRequired = listOf("search"))
        assertTrue(catalog.isSearchRequired)
    }
}
