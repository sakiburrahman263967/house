package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.model.PRESET_STREAMING_PLATFORMS
import com.sakib.mymoviehouse.data.remote.DefaultIptvPlaylists
import com.sakib.mymoviehouse.data.remote.TmdbClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultProvidersAndPlatformTest {

    @Test
    fun `all default providers addons iptv and cloudstream repos are OFF by default and kept in list`() {
        assertTrue(LocalSourcesStore.DEFAULT_ADDONS.isNotEmpty())
        assertTrue(LocalSourcesStore.DEFAULT_ADDONS.all { !it.enabled })

        assertTrue(LocalSourcesStore.DEFAULT_EMBY_SERVERS.isNotEmpty())
        assertTrue(LocalSourcesStore.DEFAULT_EMBY_SERVERS.all { !it.enabled })

        assertTrue(LocalSourcesStore.DEFAULT_CLOUDSTREAM_REPOS.isNotEmpty())
        assertTrue(LocalSourcesStore.DEFAULT_CLOUDSTREAM_REPOS.all { !it.enabled })

        assertTrue(DefaultIptvPlaylists.ALL_DEFAULTS.isNotEmpty())
        assertTrue(DefaultIptvPlaylists.ALL_DEFAULTS.all { !it.enabled })

        val directStates = LocalSourcesStore.getDirectProviderStates()
        assertTrue(directStates.isNotEmpty())
        assertTrue(directStates.values.all { !it })
    }

    @Test
    fun `HBO Max is first streaming platform and platform shelf is lazy before user tap`() {
        val first = PRESET_STREAMING_PLATFORMS.first()
        assertEquals("hbo", first.id)
        assertEquals("HBO Max", first.name)

        val initialState = PlatformShelfState()
        assertFalse(initialState.hasUserSelectedPlatform)
        assertEquals("hbo", initialState.selectedPlatform.id)
        assertTrue(initialState.categoryRows.isEmpty())
    }

    @Test
    fun `HBO Max defines multiple category rows including Movies Series Top Picks and Genres`() {
        val tmdb = TmdbClient()
        val defs = tmdb.getPlatformCategoryDefs(
            platformName = "HBO Max",
            category = "global",
            platformId = "hbo",
        )
        assertEquals(12, defs.size)
        assertTrue(defs.any { it.id == "movies" && it.title == "Movies" })
        assertTrue(defs.any { it.id == "series" && it.title == "Series" })
        assertTrue(defs.any { it.id == "top_movies" })
        assertTrue(defs.any { it.id == "top_series" })
    }
}
