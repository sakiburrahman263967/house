package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.model.Catalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultHomeCatalogPolicyTest {

    private fun sampleCatalog(
        addonId: String?,
        addonName: String?,
        id: String,
        type: String,
        name: String,
        baseUrl: String? = null,
        genres: List<String> = emptyList(),
    ): Catalog = Catalog(
        addonId = addonId,
        addonName = addonName,
        baseUrl = baseUrl,
        id = id,
        type = type,
        name = name,
        genres = genres,
    )

    @Test
    fun isCinemetaCatalog_matchesByIdNameOrBaseUrl() {
        assertTrue(DefaultHomeCatalogPolicy.isCinemetaCatalog(sampleCatalog("cinemeta", "Other", "top", "movie", "Popular")))
        assertTrue(DefaultHomeCatalogPolicy.isCinemetaCatalog(sampleCatalog("v3-meta", "Cinemeta", "top", "movie", "Popular")))
        assertTrue(
            DefaultHomeCatalogPolicy.isCinemetaCatalog(
                sampleCatalog("custom", "Movies", "top", "movie", "Popular", baseUrl = "https://v3-cinemeta.strem.io"),
            ),
        )
        assertFalse(DefaultHomeCatalogPolicy.isCinemetaCatalog(sampleCatalog("torrentio", "Torrentio", "top", "movie", "Popular")))
        assertFalse(DefaultHomeCatalogPolicy.isCinemetaCatalog(sampleCatalog("cs3-repo", "CloudStream", "top", "movie", "Movies")))
    }

    @Test
    fun selectDefaultAllRows_filtersOutNonCinemetaAndAdultCatalogs() {
        val rows = listOf(
            sampleCatalog("cinemeta", "Cinemeta", "top", "movie", "Popular"),
            sampleCatalog("cinemeta", "Cinemeta", "top", "series", "Popular"),
            sampleCatalog("cinemeta", "Cinemeta", "year", "movie", "New Releases"),
            sampleCatalog("tmdb-addon", "TMDB", "tmdb.trending", "movie", "Trending"),
            sampleCatalog("cloudstream-megarepo", "CloudStream", "cs-1", "movie", "Action"),
            sampleCatalog("bdix-server", "BDIX", "bdix-movies", "movie", "Latest HD"),
            sampleCatalog("cinemeta", "Cinemeta", "adult-feed", "movie", "Adult", genres = listOf("Adult")),
        )

        val selected = DefaultHomeCatalogPolicy.selectDefaultAllRows(rows)

        assertEquals(3, selected.size)
        assertTrue(selected.all { DefaultHomeCatalogPolicy.isCinemetaCatalog(it) })
        assertTrue(selected.none { it.isAdult })
        // Lead rows should cover a movie and a series first
        assertEquals("movie", selected[0].type)
        assertEquals("series", selected[1].type)
        // New Releases ("year" / "New") scores higher than Popular ("top")
        assertEquals("year", selected[0].id)
    }

    @Test
    fun selectDefaultAllRows_deduplicatesByCatalogKey() {
        val rows = listOf(
            sampleCatalog("cinemeta", "Cinemeta", "top", "movie", "Popular"),
            sampleCatalog("cinemeta", "Cinemeta", "top", "movie", "Popular Duplicate"),
        )

        val selected = DefaultHomeCatalogPolicy.selectDefaultAllRows(rows)
        assertEquals(1, selected.size)
    }

    @Test
    fun selectDefaultAllRows_returnsEmptyWhenNoCinemetaPresent() {
        val rows = listOf(
            sampleCatalog("torrentio", "Torrentio", "top", "movie", "Popular"),
            sampleCatalog("bdix", "BDIX", "latest", "series", "Latest"),
        )

        val selected = DefaultHomeCatalogPolicy.selectDefaultAllRows(rows)
        assertTrue(selected.isEmpty())
    }
}
