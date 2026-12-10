package com.sakib.mymoviehouse.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubioClientTest {

    @Test
    fun `pickBestTrailerMatch prefers official trailer matching year over reactions and fan-made`() {
        val items = listOf(
            YouTubioMetaItem(id = "yt_id:react1", name = "Dune Part Two Trailer REACTION"),
            YouTubioMetaItem(id = "yt_id:fan1", name = "Dune: Part Two Concept Trailer Fan-Made 2024"),
            YouTubioMetaItem(id = "yt_id:long1", name = "Dune: Part Two Trailer Breakdown 12:30"),
            YouTubioMetaItem(id = "yt_id:teaser1", name = "Dune: Part Two Teaser"),
            YouTubioMetaItem(id = "yt_id:official1", name = "Dune: Part Two | Official Trailer (2024)"),
        )

        val picked = YouTubioClient.pickBestTrailerMatch(items, title = "Dune: Part Two", year = "2024")
        assertNotNull(picked)
        assertEquals("yt_id:official1", picked?.id)
    }

    @Test
    fun `pickBestTrailerMatch rejects over-six-minute videos in fallback pool too`() {
        val items = listOf(
            YouTubioMetaItem(id = "yt_id:long2", name = "Interstellar Full Ending Explained 15 mins", description = "Breakdown"),
        )

        val picked = YouTubioClient.pickBestTrailerMatch(items, title = "Interstellar", year = "2014")
        assertNull(picked)
    }

    @Test
    fun `pickBestTrailerMatch rejects unrelated video when no exact title match exists`() {
        val items = listOf(
            YouTubioMetaItem(id = "yt_id:wrong1", name = "Woman in a Diner Funny Clip"),
            YouTubioMetaItem(id = "yt_id:wrong2", name = "Alice Diner Official Trailer (2018)"),
        )

        val picked = YouTubioClient.pickBestTrailerMatch(items, title = "Surface", year = "2022")
        assertNull(picked)
    }

    @Test
    fun `pickBestTrailerMatch allows classic series like The Simpsons 1989 to match newer official trailer`() {
        val items = listOf(
            YouTubioMetaItem(id = "yt_id:simps36", name = "The Simpsons Season 36 Official Trailer (2024)"),
            YouTubioMetaItem(id = "yt_id:simpsfan", name = "The Simpsons Movie Fan-Made Trailer"),
        )

        val picked = YouTubioClient.pickBestTrailerMatch(
            metas = items,
            title = "The Simpsons",
            year = "1989",
            isSeriesSeasonQuery = false,
        )
        assertNotNull(picked)
        assertEquals("yt_id:simps36", picked?.id)
    }
}
