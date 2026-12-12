package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.model.Catalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultCatalogPolicyTest {

    private fun sampleCatalog(
        addonId: String,
        name: String,
        id: String = "cs_1",
        type: String = "movie",
        pluginName: String? = null,
    ): Catalog = Catalog(
        addonId = addonId,
        addonName = "[CloudStream] $name",
        pluginName = pluginName,
        id = id,
        type = type,
        name = name,
        genres = listOf("Adult"),
    )

    private fun fullDefs(): List<Catalog> = listOf(
        sampleCatalog("cloudstream-eporner", "Eporner (18+)", "cs_eporner"),
        sampleCatalog("cloudstream-xvideos", "Xvideos (18+)", "cs_xvideos"),
        sampleCatalog("cloudstream-hentai", "Hentai (18+)", "cs_hentai"),
        sampleCatalog("cloudstream-javporn", "JavPorn (18+)", "cs_javporn"),
        sampleCatalog("cloudstream-pornhub", "Pornhub (18+)", "cs_pornhub"),
        sampleCatalog("cloudstream-xhamster", "XHamster (18+)", "cs_xhamster"),
        sampleCatalog("cloudstream-xnxx", "XNXX (18+)", "cs_xnxx"),
        sampleCatalog("cloudstream-aznude", "AzNude (18+)", "cs_aznude", pluginName = "AzNude"),
        sampleCatalog("cloudstream-aznude-repo", "AzNude (18+)", "cs_aznude_repo", pluginName = "AzNude"),
        sampleCatalog("cloudstream-film1k", "Film1K (18+)", "cs_film1k", pluginName = "Film1K"),
    )

    @Test
    fun featuredCatalogs_returnsCuratedEightInOrder() {
        val featured = AdultCatalogPolicy.featuredCatalogs(fullDefs())

        assertEquals(8, featured.size)
        assertEquals(
            listOf("cs_film1k", "cs_aznude", "cs_aznude_repo", "cs_xnxx", "cs_xhamster", "cs_pornhub", "cs_javporn", "cs_hentai"),
            featured.map { it.id },
        )
    }

    @Test
    fun featuredCatalogs_skipsMissingSlotsWithoutSubstitution() {
        val defs = listOf(
            sampleCatalog("cloudstream-eporner", "Eporner (18+)", "cs_eporner"),
            sampleCatalog("cloudstream-film1k", "Film1K (18+)", "cs_film1k"),
            sampleCatalog("cloudstream-aznude", "AzNude (18+)", "cs_aznude"),
        )

        val featured = AdultCatalogPolicy.featuredCatalogs(defs)

        assertEquals(listOf("cs_film1k", "cs_aznude"), featured.map { it.id })
        assertTrue(featured.none { it.id == "cs_eporner" })
    }

    @Test
    fun featuredCatalogs_matchesJavPornViaJavAndPorn() {
        val defs = listOf(
            sampleCatalog("cloudstream-jav", "Jav (18+)", "cs_javporn"),
        )

        val featured = AdultCatalogPolicy.featuredCatalogs(defs)

        assertEquals(listOf("cs_javporn"), featured.map { it.id })
    }

    @Test
    fun sortPinnedFirst_keepsCuratedFirstThenRest() {
        val sorted = AdultCatalogPolicy.sortPinnedFirst(fullDefs())

        assertEquals(10, sorted.size)
        assertEquals("cs_film1k", sorted[0].id)
        assertEquals(setOf("cs_aznude", "cs_aznude_repo"), sorted.subList(1, 3).map { it.id }.toSet())
        assertEquals("cs_xnxx", sorted[3].id)
        assertEquals("cs_xhamster", sorted[4].id)
        assertEquals("cs_pornhub", sorted[5].id)
        assertEquals("cs_javporn", sorted[6].id)
        assertEquals("cs_hentai", sorted[7].id)
        assertEquals(setOf("cs_eporner", "cs_xvideos"), sorted.subList(8, 10).map { it.id }.toSet())
    }
}
