package com.sakib.mymoviehouse.data.repository

import com.google.gson.Gson
import com.sakib.mymoviehouse.data.model.Meta
import com.sakib.mymoviehouse.data.model.Season
import com.sakib.mymoviehouse.data.model.Video
import org.junit.Assert.assertEquals
import org.junit.Test

class SeriesMetaNormalizationTest {

    @Test
    fun normalizeMetaSeasonsModelDerivesAllSeasonsEvenWhenPartialSeasonsExist() {
        val partialSeasons = listOf(Season(seasonNumber = 1, name = "Season 1", episodeCount = 0))
        val videos = buildList {
            for (ep in 1..9) add(Video(id = "tt16358384:1:$ep", season = 1, episode = ep, title = "S1E$ep"))
            for (ep in 1..10) add(Video(id = "tt16358384:2:$ep", season = 2, episode = ep, title = "S2E$ep"))
            for (ep in 1..10) add(Video(id = "tt16358384:3:$ep", season = 3, episode = ep, title = "S3E$ep"))
            for (ep in 1..10) add(Video(id = "tt16358384:4:$ep", season = 4, episode = ep, title = "S4E$ep"))
            add(Video(id = "tt16358384:0:1", season = 0, episode = 1, title = "Special 1"))
        }
        val meta = Meta(
            id = "tt16358384",
            type = "series",
            name = "Tulsa King",
            seasons = partialSeasons,
            videos = videos,
        )

        val normalized = normalizeMetaSeasonsModel(meta)

        assertEquals(listOf(1, 2, 3, 4, 0), normalized.seasons.map { it.seasonNumber })
        assertEquals(listOf(9, 10, 10, 10, 1), normalized.seasons.map { it.episodeCount })
        assertEquals(4, normalized.totalSeasons)
        assertEquals(40, normalized.totalEpisodes)
    }

    @Test
    fun extractSeriesTargetParsesStandardAndPrefixedIds() {
        assertEquals(Triple("tt16358384", 2, 5), extractSeriesTarget("tt16358384:2:5", isSeries = true))
        assertEquals(Triple("tmdb:153312", 3, 7), extractSeriesTarget("tmdb:153312:3:7", isSeries = true))
        assertEquals(Triple("mb:999", 1, 2), extractSeriesTarget("mb:999:1:2", isSeries = true))
        assertEquals(Triple("kitsu:42", 2, 12), extractSeriesTarget("kitsu:42:2:12", isSeries = true))
        assertEquals(Triple("tmdb:153312", 1, 1), extractSeriesTarget("tmdb:153312", isSeries = true))
        assertEquals(Triple("tt16358384", 0, 0), extractSeriesTarget("tt16358384", isSeries = false))
    }

    @Test
    fun gsonParsesCinemetaTrailersField() {
        val json = """
            {
              "id": "tt16358384",
              "type": "series",
              "name": "Tulsa King",
              "trailers": [
                {"source": "aaQSScwZPbA", "type": "Trailer"}
              ]
            }
        """.trimIndent()
        val parsed = Gson().fromJson(json, Meta::class.java)
        assertEquals(1, parsed.safeTrailers.size)
        assertEquals("aaQSScwZPbA", parsed.safeTrailers.first().source)
        assertEquals("Trailer", parsed.safeTrailers.first().type)
    }
}
