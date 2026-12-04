package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CatalogExtra
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogRequiredExtraTest {
    @Test fun catalogWithRequiredGenreExtraNotHomeEligible() {
        val c = Catalog(type = "movie", id = "x", name = "X", extraRequired = listOf("genre"))
        assertTrue(c.hasRequiredExtra)
    }
    @Test fun catalogWithRequiredGenreExtraObjectNotHomeEligible() {
        val c = Catalog(type = "movie", id = "x", name = "X", extra = listOf(CatalogExtra(name = "genre", isRequired = true)))
        assertTrue(c.hasRequiredExtra)
    }
    @Test fun plainCatalogIsHomeEligible() {
        val c = Catalog(type = "movie", id = "x", name = "X")
        assertFalse(c.hasRequiredExtra)
    }
}
