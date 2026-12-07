package com.sakib.mymoviehouse.data.remote

import com.sakib.mymoviehouse.data.model.IptvChannel
import com.sakib.mymoviehouse.data.model.IptvPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.StringReader

class IptvM3uStage9Test {

    @Test
    fun `default playlists seed idempotently and stay removed unless restored`() {
        val seededOnce = DefaultIptvPlaylists.seedMissingDefaults(emptyList())
        assertEquals(2, seededOnce.size)
        assertTrue(seededOnce.any { it.id == DefaultIptvPlaylists.BUILTIN_PUBLIC_ID && !it.adult })
        assertTrue(seededOnce.any { it.id == DefaultIptvPlaylists.BUILTIN_ADULT_ID && it.adult })

        val seededTwice = DefaultIptvPlaylists.seedMissingDefaults(seededOnce)
        assertEquals(2, seededTwice.size)

        // Removing the adult built-in must NOT re-seed it on next boot
        val afterUserRemove = seededTwice.filterNot { it.id == DefaultIptvPlaylists.BUILTIN_ADULT_ID }
        val afterReboot = DefaultIptvPlaylists.seedMissingDefaults(
            existing = afterUserRemove,
            removedBuiltinIds = setOf(DefaultIptvPlaylists.BUILTIN_ADULT_ID),
        )
        assertEquals(1, afterReboot.size)
        assertEquals(DefaultIptvPlaylists.BUILTIN_PUBLIC_ID, afterReboot.first().id)

        // Restore defaults brings removed built-ins back disabled by default
        val restored = DefaultIptvPlaylists.restoreDefaults(afterReboot)
        assertEquals(2, restored.size)
        assertTrue(restored.none { it.enabled })
    }

    @Test
    fun `streaming m3u parser extracts extvlcopt headers deterministic ids and batches`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="ch1" tvg-logo="https://img.example.com/1.png" group-title="Sports",Arena Sports HD
            #EXTVLCOPT:http-user-agent=CustomPlayer/1.0
            #EXTVLCOPT:http-referrer=https://ref.example.com/
            https://stream.example.com/sports/index.m3u8
            #EXTINF:-1 group-title="News",World News 24
            https://stream.example.com/news/live.m3u8
            #EXTINF:-1,Bad Scheme
            javascript:alert(1)
            #EXTINF:-1 group-title="Movies",Cinema One
            https://stream.example.com/movies/one.m3u8
        """.trimIndent()

        val client = IptvClient()
        val batches = mutableListOf<List<IptvChannel>>()
        val parsed = BufferedReader(StringReader(m3u)).use { reader ->
            client.parseM3uStream(
                reader = reader,
                playlistId = DefaultIptvPlaylists.BUILTIN_PUBLIC_ID,
                playlistName = "Public IPTV (Play1)",
                isAdult = false,
                batchSize = 2,
                onBatch = { batches.add(it) },
            )
        }

        assertEquals(3, parsed.size)
        assertEquals(2, batches.size) // batch of 2, then final batch of 1

        val first = parsed.first()
        assertEquals("Arena Sports HD", first.name)
        assertEquals("Sports", first.category)
        assertEquals("CustomPlayer/1.0", first.headers["User-Agent"])
        assertEquals("https://ref.example.com/", first.headers["Referer"])

        val reparsed = BufferedReader(StringReader(m3u)).use { reader ->
            client.parseM3uStream(
                reader = reader,
                playlistId = DefaultIptvPlaylists.BUILTIN_PUBLIC_ID,
                playlistName = "Public IPTV (Play1)",
                isAdult = false,
            )
        }
        assertEquals(parsed.map { it.id }, reparsed.map { it.id })
    }

    @Test
    fun `adult 18+ channels are strictly isolated from All and regular categories`() {
        val publicPl = DefaultIptvPlaylists.PUBLIC_PLAYLIST
        val adultPl = DefaultIptvPlaylists.ADULT_PLAYLIST
        val customUntaggedPl = IptvPlaylist(
            id = "custom-normal",
            name = "My Family",
            type = "m3u",
            url = "https://example.com/family.m3u",
            adult = true,
        )

        val channels = listOf(
            IptvChannel(
                id = "c1",
                name = "Sports Live",
                group = "Sports",
                category = "Sports",
                url = "https://public.example.com/sports.m3u8",
                playlistName = publicPl.name,
                playlistId = publicPl.id,
                adult = false,
            ),
            IptvChannel(
                id = "c2",
                name = "After Hours",
                group = "VIP",
                category = "VIP",
                url = "https://adult.example.com/vip.m3u8",
                playlistName = adultPl.name,
                playlistId = adultPl.id,
                adult = true,
            ),
            IptvChannel(
                id = "c3",
                name = "Tagged Adult Only",
                group = "Entertainment",
                category = "Entertainment",
                url = "https://custom.example.com/ch3.m3u8",
                playlistName = customUntaggedPl.name,
                playlistId = customUntaggedPl.id,
                adult = false,
            ),
        )

        val playlists = listOf(publicPl, adultPl, customUntaggedPl)
        val catDetector: (IptvChannel) -> String = { it.category ?: "Entertainment" }

        // Before 18+ confirmation: Adult 18+ hidden completely, All only has 1 channel
        val unconfirmedCounts = DefaultIptvPlaylists.computeVisibleCategoryCounts(
            channels = channels,
            playlists = playlists,
            adultConfirmed = false,
            categoryDetector = catDetector,
        )
        assertEquals(1, unconfirmedCounts["All"])
        assertFalse(unconfirmedCounts.containsKey("Adult 18+"))

        val unconfirmedAll = DefaultIptvPlaylists.filterChannelsForSelection(
            channels = channels,
            playlists = playlists,
            adultConfirmed = false,
            selectedCategory = "All",
            categoryDetector = catDetector,
        )
        assertEquals(listOf("c1"), unconfirmedAll.map { it.id })

        // Even AFTER 18+ confirmation, "All" stays family-safe (only c1); "Adult 18+" shows c2 & c3
        val confirmedCounts = DefaultIptvPlaylists.computeVisibleCategoryCounts(
            channels = channels,
            playlists = playlists,
            adultConfirmed = true,
            categoryDetector = catDetector,
        )
        assertEquals(1, confirmedCounts["All"])
        assertEquals(2, confirmedCounts["Adult 18+"])

        val confirmedAll = DefaultIptvPlaylists.filterChannelsForSelection(
            channels = channels,
            playlists = playlists,
            adultConfirmed = true,
            selectedCategory = "All",
            categoryDetector = catDetector,
        )
        assertEquals(listOf("c1"), confirmedAll.map { it.id })

        val confirmedAdult = DefaultIptvPlaylists.filterChannelsForSelection(
            channels = channels,
            playlists = playlists,
            adultConfirmed = true,
            selectedCategory = "Adult 18+",
            categoryDetector = catDetector,
        )
        assertEquals(listOf("c2", "c3"), confirmedAdult.map { it.id })

        // Toggling customUntaggedPl.adult = false returns c3 to normal "All"
        val playlistsUntoggled = listOf(publicPl, adultPl, customUntaggedPl.copy(adult = false))
        val afterToggleOffAll = DefaultIptvPlaylists.filterChannelsForSelection(
            channels = channels,
            playlists = playlistsUntoggled,
            adultConfirmed = false,
            selectedCategory = "All",
            categoryDetector = catDetector,
        )
        assertEquals(listOf("c1", "c3"), afterToggleOffAll.map { it.id })
    }
}
