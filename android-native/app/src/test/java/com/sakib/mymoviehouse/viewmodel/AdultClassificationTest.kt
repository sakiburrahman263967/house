package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.model.Catalog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultClassificationTest {

    @Test
    fun testAdultSwimNotClassifiedAsAdult() {
        val cat = Catalog(
            addonId = "stremio-cinemeta",
            addonName = "Cinemeta",
            name = "Adult Swim",
            id = "tv_adult_swim",
            genres = listOf("Animation", "Comedy"),
        )
        assertFalse("Adult Swim should not be classified as adult", SettingsViewModel.isAdultCatalogDef(cat))
    }

    @Test
    fun testAdultSwimOriginalsNotClassifiedAsAdult() {
        val cat = Catalog(
            addonId = "stremio-cinemeta",
            addonName = "Cinemeta",
            name = "Adult Swim Originals",
            id = "tv_adult_swim_orig",
            genres = listOf("Animation", "Action"),
        )
        assertFalse("Adult Swim Originals should not be classified as adult", SettingsViewModel.isAdultCatalogDef(cat))
    }

    @Test
    fun testFilm1kProviderClassifiedAsAdult() {
        val cat = Catalog(
            addonId = "cloudstream-Film1K",
            addonName = "Film1K",
            name = "Classic Movies",
            id = "film1k_movies",
            genres = listOf("Drama"),
        )
        assertTrue("Film1K provider catalog should be classified as adult", SettingsViewModel.isAdultCatalogDef(cat))
    }

    @Test
    fun testAddonCatalogWith18PlusGenreClassifiedAsAdult() {
        val cat = Catalog(
            addonId = "custom-addon",
            addonName = "Custom Addon",
            name = "Special Hub",
            id = "hub_18plus",
            genres = listOf("18+", "Special"),
        )
        assertTrue("Catalog with 18+ genre should be classified as adult", SettingsViewModel.isAdultCatalogDef(cat))
    }
}
