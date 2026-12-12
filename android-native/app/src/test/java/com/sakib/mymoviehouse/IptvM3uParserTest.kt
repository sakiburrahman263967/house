package com.sakib.mymoviehouse

import com.sakib.mymoviehouse.data.remote.CloudStreamClient
import com.sakib.mymoviehouse.data.remote.IptvClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvM3uParserTest {

    @Test
    fun `findExtinfTitleComma ignores commas inside quoted attributes`() {
        val client = IptvClient()
        val line = """#EXTINF:-1 tvg-id="ch1" tvg-name="News, World",Channel One, HD"""
        val commaIdx = client.findExtinfTitleComma(line)
        assertEquals("Channel One, HD", line.substring(commaIdx + 1))
    }

    @Test
    fun `parseM3u handles UTF-8 BOM, quoted group commas, EXTVLCOPT headers, and tvg-id fallback`() {
        val client = IptvClient()
        val m3u = """
            |${'\uFEFF'}#EXTM3U
            |#EXTINF:-1 tvg-name="BBC, World" group-title="News, Live" tvg-logo="https://img/bbc.png",BBC World News, HD
            |#EXTVLCOPT:http-user-agent=VLC/3.0
            |#EXTVLCOPT:http-referrer=https://news.example.com/
            |https://stream.example.com/bbc/index.m3u8
            |#EXTINF:-1 tvg-id="sports-1" group-title="Sports",Arena Sports
            |http://stream.example.com/arena.ts
        """.trimMargin()

        val channels = client.parseM3u(m3u, playlistName = "Test IPTV", playlistId = "pl-1")
        assertEquals(2, channels.size)

        val ch1 = channels[0]
        assertEquals("BBC World News, HD", ch1.name)
        assertEquals("News, Live", ch1.rawGroup)
        assertEquals("News", ch1.category)
        assertEquals("VLC/3.0", ch1.headers["User-Agent"])
        assertEquals("https://news.example.com/", ch1.headers["Referer"])
        assertEquals("https://stream.example.com/bbc/index.m3u8", ch1.url)
        assertTrue(ch1.id.startsWith("iptv:"))

        val ch2 = channels[1]
        assertEquals("Arena Sports", ch2.name)
        assertEquals("Sports", ch2.category)
        assertEquals("http://stream.example.com/arena.ts", ch2.url)
    }

    @Test
    fun `parseRepoNameAndInput splits optional Display Name prefix from URL`() {
        val cs = CloudStreamClient()
        val (customName, url) = cs.parseRepoNameAndInput("My Custom Repo : https://example.com/repo.json")
        assertEquals("My Custom Repo", customName)
        assertEquals("https://example.com/repo.json", url)

        val (none, plainUrl) = cs.parseRepoNameAndInput("https://example.com/repo.json")
        assertNull(none)
        assertEquals("https://example.com/repo.json", plainUrl)
    }
}
