package com.sakib.mymoviehouse.util

import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.model.mergeCastLists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaImageUrlTest {

    @Test
    fun `null blank and sentinel values return null`() {
        assertNull(MediaImageUrl.normalizeCastPhoto(null))
        assertNull(MediaImageUrl.normalizeCastPhoto(""))
        assertNull(MediaImageUrl.normalizeCastPhoto("   "))
        assertNull(MediaImageUrl.normalizePoster("null"))
        assertNull(MediaImageUrl.normalizePoster("NULL"))
        assertNull(MediaImageUrl.normalizePoster("undefined"))
        assertNull(MediaImageUrl.normalizeBackdrop("N/A"))
        assertNull(MediaImageUrl.normalizeBackdrop("none"))
        assertNull(MediaImageUrl.normalizeCastPhoto("about:blank"))
    }

    @Test
    fun `absolute and protocol-relative urls are preserved`() {
        val httpsUrl = "https://image.tmdb.org/t/p/w185/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg"
        val httpUrl = "http://cdn.example.com/poster.jpg"
        assertEquals(httpsUrl, MediaImageUrl.normalizeCastPhoto(httpsUrl))
        assertEquals(httpUrl, MediaImageUrl.normalizePoster(httpUrl))
        assertEquals(
            "https://cdn.example.com/images/poster.webp",
            MediaImageUrl.normalizePoster("//cdn.example.com/images/poster.webp"),
        )
    }

    @Test
    fun `leading slash TMDB paths resolve to image tmdb org even with addon baseUrl`() {
        val addonBase = "https://some-stremio-addon.example.com"
        assertEquals(
            "https://image.tmdb.org/t/p/w185/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg",
            MediaImageUrl.normalizeCastPhoto("/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg", addonBase),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w500/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg",
            MediaImageUrl.normalizePoster("/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg", addonBase),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w780/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg",
            MediaImageUrl.normalizeBackdrop("/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg", addonBase),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/w185/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg",
            MediaImageUrl.normalizeCastPhoto("4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg"),
        )
        assertEquals(
            "https://image.tmdb.org/t/p/original/abc.jpg",
            MediaImageUrl.normalizePoster("/t/p/original/abc.jpg", addonBase),
        )
    }

    @Test
    fun `multi-segment addon-relative paths join with addon baseUrl`() {
        val addonBase = "https://addon.example.com/"
        assertEquals(
            "https://addon.example.com/img/posters/123.jpg",
            MediaImageUrl.normalizePoster("/img/posters/123.jpg", addonBase),
        )
        assertEquals(
            "https://addon.example.com/avatars/actor.png",
            MediaImageUrl.normalizeCastPhoto("/avatars/actor.png", addonBase),
        )
        assertEquals(
            "https://addon.example.com/poster.jpg",
            MediaImageUrl.normalizePoster("/poster.jpg", addonBase),
        )
    }

    @Test
    fun `local storage and content paths are kept untouched`() {
        assertEquals("/storage/emulated/0/poster.jpg", MediaImageUrl.normalizePoster("/storage/emulated/0/poster.jpg"))
        assertEquals("/data/user/0/cache/img.png", MediaImageUrl.normalizeCastPhoto("/data/user/0/cache/img.png"))
        assertEquals("file:///tmp/a.jpg", MediaImageUrl.normalizePoster("file:///tmp/a.jpg"))
    }

    @Test
    fun `known placeholder urls and imgur removed responses are rejected`() {
        assertNull(MediaImageUrl.normalizePoster("https://i.imgur.com/removed.png"))
        assertNull(MediaImageUrl.normalizePoster("https://i.imgur.com/removed.png?1"))
        assertNull(MediaImageUrl.normalizePoster("https://imgur.com/"))
        assertNull(MediaImageUrl.normalizePoster("https://image.tmdb.org/t/p/w500/null"))
        assertNull(MediaImageUrl.normalizeCastPhoto("https://image.tmdb.org/t/p/w185/undefined"))

        assertTrue(MediaImageUrl.isKnownPlaceholderResponse("https://i.imgur.com/abc.png", "image/png", 503L))
        assertTrue(MediaImageUrl.isKnownPlaceholderResponse("https://imgur.com/", "text/html; charset=utf-8", 6675L))
        assertTrue(MediaImageUrl.isKnownPlaceholderResponse("https://example.com/404.jpg", "text/html", 1200L))
        assertFalse(MediaImageUrl.isKnownPlaceholderResponse("https://i.imgur.com/valid.jpg", "image/jpeg", 48210L))
        assertFalse(MediaImageUrl.isKnownPlaceholderResponse("https://image.tmdb.org/t/p/w185/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg", "image/jpeg", 12990L))

        assertTrue(MediaImageUrl.isImgurRemovedDimensions("https://i.imgur.com/abc.png", 161, 81))
        assertFalse(MediaImageUrl.isImgurRemovedDimensions("https://i.imgur.com/abc.png", 300, 450))
        assertFalse(MediaImageUrl.isImgurRemovedDimensions("https://cdn.example.com/abc.png", 161, 81))
    }

    @Test
    fun `initials and imdb image resizing work as expected`() {
        assertEquals("KR", MediaImageUrl.initialsForName("Keanu Reeves"))
        assertEquals("RD", MediaImageUrl.initialsForName("Robert Downey Jr."))
        assertEquals("ZE", MediaImageUrl.initialsForName("Zendaya"))
        assertEquals("?", MediaImageUrl.initialsForName("   "))
        assertEquals("?", MediaImageUrl.initialsForName(null))

        val rawImdb = "https://m.media-amazon.com/images/M/MV5BNDEzOTdhNDUt._V1_.jpg"
        assertEquals(
            "https://m.media-amazon.com/images/M/MV5BNDEzOTdhNDUt._V1_UX240_.jpg",
            MediaImageUrl.resizeImdbImageUrl(rawImdb, 240),
        )
    }

    @Test
    fun `mergeCastLists preserves primary order and fills missing photos and roles`() {
        val primary = listOf(
            CastMember(name = "Keanu Reeves"),
            CastMember(name = "Laurence Fishburne", character = "Morpheus"),
        )
        val secondary = listOf(
            CastMember(name = "keanu reeves", character = "Neo", photo = "/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg"),
            CastMember(name = "Carrie-Anne Moss", character = "Trinity", photo = "https://cdn.example.com/cam.jpg"),
        )
        val merged = mergeCastLists(primary, secondary)
        assertEquals(3, merged.size)
        assertEquals("Keanu Reeves", merged[0].name)
        assertEquals("Neo", merged[0].character)
        assertEquals("https://image.tmdb.org/t/p/w185/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg", merged[0].photo)
        assertEquals("Laurence Fishburne", merged[1].name)
        assertEquals("Morpheus", merged[1].character)
        assertNull(merged[1].photo)
        assertEquals("Carrie-Anne Moss", merged[2].name)
    }

    @Test
    fun `matchesPlatformBrand matches exact brand tokens without matching unrelated titles`() {
        assertTrue(
            MediaImageUrl.matchesPlatformBrand(
                title = "Charmsukh (Ullu Originals) S01",
                description = "Hindi web series",
                genres = listOf("Drama"),
                addonName = "Film1K",
                brandQueries = listOf("ullu"),
            )
        )
        assertFalse(
            MediaImageUrl.matchesPlatformBrand(
                title = "Classic 1974 European Film",
                description = "Vintage cinema drama",
                genres = listOf("Adult", "Classic"),
                addonName = "Film1K",
                brandQueries = listOf("ullu"),
            )
        )
        assertFalse(
            MediaImageUrl.matchesPlatformBrand(
                title = "Saltwater Story",
                description = "Ocean tale",
                genres = emptyList(),
                addonName = null,
                brandQueries = listOf("altt"),
            )
        )
        assertTrue(
            MediaImageUrl.matchesPlatformBrand(
                title = "Gandii Baat",
                description = "An ALTBalaji series",
                genres = emptyList(),
                addonName = null,
                brandQueries = listOf("altbalaji", "alt balaji", "altt"),
            )
        )
    }
}
