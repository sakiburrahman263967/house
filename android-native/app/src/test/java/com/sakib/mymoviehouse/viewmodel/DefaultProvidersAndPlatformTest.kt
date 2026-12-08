package com.sakib.mymoviehouse.viewmodel

import com.sakib.mymoviehouse.data.local.LocalSourcesStore
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.model.Catalog
import com.sakib.mymoviehouse.data.model.CloudStreamRepo
import com.sakib.mymoviehouse.data.model.PRESET_STREAMING_PLATFORMS
import com.sakib.mymoviehouse.data.model.Stream
import com.sakib.mymoviehouse.data.remote.AdultPlatformCatalogHelper
import com.sakib.mymoviehouse.data.remote.CloudStreamClient
import com.sakib.mymoviehouse.data.remote.CloudstreamPluginLoader
import com.sakib.mymoviehouse.data.remote.DefaultIptvPlaylists
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.data.remote.TmdbClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultProvidersAndPlatformTest {

    @Test
    fun `all default addons repos and iptv playlists are ON by default while Home catalogs stay OFF`() {
        assertTrue(LocalSourcesStore.DEFAULT_ADDONS.isNotEmpty())
        assertTrue(LocalSourcesStore.DEFAULT_ADDONS.all { it.enabled })

        assertTrue(LocalSourcesStore.DEFAULT_EMBY_SERVERS.isNotEmpty())
        assertTrue(LocalSourcesStore.DEFAULT_EMBY_SERVERS.all { it.enabled })

        assertTrue(LocalSourcesStore.DEFAULT_CLOUDSTREAM_REPOS.isNotEmpty())
        assertTrue(LocalSourcesStore.DEFAULT_CLOUDSTREAM_REPOS.all { it.enabled })

        assertTrue(DefaultIptvPlaylists.ALL_DEFAULTS.isNotEmpty())
        assertTrue(DefaultIptvPlaylists.ALL_DEFAULTS.all { it.enabled })

        val directStates = LocalSourcesStore.getDirectProviderStates()
        assertTrue(directStates.isNotEmpty())
        assertTrue(directStates.values.all { it })

        // Home catalog sections must stay disabled/OFF initially and TMDB key blank (0 API keys)
        assertTrue(PrefsStore.getEnabledHomeSections().isEmpty())
        assertTrue(PrefsStore.getTmdbApiKey().isEmpty())
    }

    @Test
    fun `regional YouTubio and CloudStream repos are seeded enabled with Redowan prioritized first`() {
        val youtubio = LocalSourcesStore.DEFAULT_ADDONS.firstOrNull { it.id == "youtubio" }
        assertNotNull(youtubio)
        assertEquals("https://youtubio.elfhosted.com/%7B%7D/manifest.json", youtubio?.manifestUrl)
        assertTrue(youtubio?.enabled == true)

        val repos = LocalSourcesStore.DEFAULT_CLOUDSTREAM_REPOS
        assertEquals("cs-repo-redowan", repos.first().id)
        assertEquals("https://raw.githubusercontent.com/redowan99/Redowan-CloudStream/master/repo.json", repos.first().url)
        assertTrue(repos.any { it.url == "https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo" && it.enabled })
        assertTrue(repos.any { it.url == "https://raw.githubusercontent.com/keyiflerolsun/Kekik-cloudstream/master/repo.json" && it.enabled })
    }

    @Test
    fun `CloudStreamClient strips cloudstreamrepo prefix and preserves extensionless repo endpoint`() {
        val client = CloudStreamClient()
        assertEquals(
            "https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo",
            client.normalizeRepoUrl("cloudstreamrepo://https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo",
            client.normalizeRepoUrl("cloudstreamrepo://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/redowan99/Redowan-CloudStream/master/repo.json",
            client.normalizeRepoUrl("cloudstreamrepo://https://raw.githubusercontent.com/redowan99/Redowan-CloudStream/master/repo.json"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/keyiflerolsun/Kekik-cloudstream/master/repo.json",
            client.normalizeRepoUrl("cloudstreamrepo://raw.githubusercontent.com/keyiflerolsun/Kekik-cloudstream/master/repo.json"),
        )
    }

    @Test
    fun `prioritizeRepos always places Redowan first ahead of other repos`() {
        val shuffled = listOf(
            CloudStreamRepo(id = "cs-repo-phisher", name = "Phisher", url = "https://example.com/phisher/repo.json", builtin = true),
            CloudStreamRepo(id = "cs-repo-kekik", name = "Kekik", url = "https://raw.githubusercontent.com/keyiflerolsun/Kekik-cloudstream/master/repo.json", builtin = true),
            CloudStreamRepo(id = "cs-repo-re3arabi", name = "re-3arabi", url = "https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/main/repo", builtin = true),
            CloudStreamRepo(id = "cs-repo-redowan", name = "Redowan", url = "https://raw.githubusercontent.com/redowan99/Redowan-CloudStream/master/repo.json", builtin = true),
        )
        val sorted = LocalSourcesStore.prioritizeRepos(shuffled)
        assertEquals("cs-repo-redowan", sorted.first().id)
        assertEquals(0, LocalSourcesStore.repoPriorityRank(sorted.first()))
    }

    @Test
    fun `CloudstreamPluginLoader cs3 ID encoding and YouTubio direct stream resolution work cleanly`() {
        val encoded = CloudstreamPluginLoader.encodeCs3Id("RedowanRepo:Ullu", "https://example.com/drama/ep-1")
        assertTrue(CloudstreamPluginLoader.isCs3Id(encoded))
        val decoded = CloudstreamPluginLoader.decodeCs3Id(encoded)
        assertEquals("RedowanRepo:Ullu" to "https://example.com/drama/ep-1", decoded)

        val directYtStream = Stream(
            name = "[YouTubio] 1080p",
            title = "Pakistani Drama Episode 1",
            url = "https://rr3---sn-test.googlevideo.com/videoplayback?id=123",
            ytId = "dQw4w9WgXcQ",
            addonId = "youtubio",
        )
        val resolvedDirect = StreamUrlResolver.resolve(directYtStream)
        assertNotNull(resolvedDirect)
        assertTrue(resolvedDirect?.isPlayable == true)

        val ytOnlyStream = Stream(
            name = "[YouTubio] YouTube",
            title = "Trailer",
            ytId = "dQw4w9WgXcQ",
            externalUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            addonId = "youtubio",
        )
        val resolvedYtOnly = StreamUrlResolver.resolve(ytOnlyStream)
        assertNotNull(resolvedYtOnly)
        assertFalse(resolvedYtOnly?.isPlayable == true)
        assertEquals("YouTube", resolvedYtOnly?.modeBadge)
    }

    @Test
    fun `HBO Max is first streaming platform and exposes 12 category rows`() {
        val first = PRESET_STREAMING_PLATFORMS.first()
        assertEquals("hbo", first.id)
        assertEquals("HBO Max", first.name)

        val initialState = PlatformShelfState()
        assertFalse(initialState.hasUserSelectedPlatform)
        assertEquals("hbo", initialState.selectedPlatform.id)
        assertTrue(initialState.categoryRows.isEmpty())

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

    @Test
    fun `adult platform routing detects Ullu and ALTT without matching HBO or Netflix`() {
        assertTrue(AdultPlatformCatalogHelper.isAdultPlatformRequest("Ullu", "adult", "ullu"))
        assertTrue(AdultPlatformCatalogHelper.isAdultPlatformRequest("ALTT (ALTBalaji)", "adult", "altt"))
        assertTrue(AdultPlatformCatalogHelper.isAdultPlatformRequest("Ullu", null, "ullu"))
        assertFalse(AdultPlatformCatalogHelper.isAdultPlatformRequest("HBO Max", "global", "hbo"))
        assertFalse(AdultPlatformCatalogHelper.isAdultPlatformRequest("Netflix", "global", "netflix"))

        val tmdb = TmdbClient()
        val ulluDefs = tmdb.getPlatformCategoryDefs("Ullu", "adult", "ullu")
        val alttDefs = tmdb.getPlatformCategoryDefs("ALTT (ALTBalaji)", "adult", "altt")
        assertEquals(12, ulluDefs.size)
        assertEquals(12, alttDefs.size)
        assertTrue(ulluDefs.any { it.id == "movies" && it.title == "Movies" })
        assertTrue(alttDefs.any { it.id == "series" && it.title == "Series" })
    }

    @Test
    fun `pinned adult sorting keeps Film1K and AzNude first while preserving Ullu ALTT and rest`() {
        val sample = listOf(
            Catalog(addonId = "cxxx-generic", id = "gen1", type = "movie", name = "Generic Channel"),
            Catalog(addonId = "cloudstream-altt", id = "cs_altt", type = "movie", name = "ALTT (ALTBalaji)", pluginName = "ALTT"),
            Catalog(addonId = "aznude", id = "az_recent", type = "movie", name = "AzNude Celebs"),
            Catalog(addonId = "cloudstream-ullu", id = "cs_ullu", type = "movie", name = "Ullu Originals", pluginName = "Ullu"),
            Catalog(addonId = "film1k", id = "film1k_top", type = "movie", name = "Film1K Uncut"),
        )
        val sorted = AdultPlatformCatalogHelper.sortAdultCatalogsFilm1kAzNudePinnedFirst(sample)
        assertEquals("film1k_top", sorted[0].id)
        assertEquals("az_recent", sorted[1].id)
        assertTrue(sorted.any { it.id == "cs_ullu" })
        assertTrue(sorted.any { it.id == "cs_altt" })
        assertEquals("gen1", sorted.last().id)

        val curated = AdultPlatformCatalogHelper.curateTop12AdultCatalogs(sample)
        assertEquals(5, curated.size)
        assertTrue(curated.any { it.id == "cs_ullu" })
        assertTrue(curated.any { it.id == "cs_altt" })
    }

    @Test
    fun `PrefsStore setAdultConfirmed updates both getter and StateFlow`() {
        val prev = PrefsStore.isAdultConfirmed()
        try {
            PrefsStore.setAdultConfirmed(false)
            assertFalse(PrefsStore.isAdultConfirmed())
            assertFalse(PrefsStore.adultConfirmed.value)

            PrefsStore.setAdultConfirmed(true)
            assertTrue(PrefsStore.isAdultConfirmed())
            assertTrue(PrefsStore.adultConfirmed.value)
        } finally {
            PrefsStore.setAdultConfirmed(prev)
        }
    }
}
