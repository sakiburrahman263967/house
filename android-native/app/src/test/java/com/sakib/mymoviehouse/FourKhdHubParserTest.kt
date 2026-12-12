package com.sakib.mymoviehouse

import com.sakib.mymoviehouse.data.remote.FourKhdHubClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class FourKhdHubParserTest {

    @Test
    fun `parseSearch extracts movies and series within base domain`() {
        val html = """
            <html><body>
              <a class="movie-card" href="/inception-2010-dual-audio/">
                <img src="https://img.example.com/inception.jpg" />
                <div class="movie-card-title">Inception</div>
                <div class="movie-card-meta">2010 • 2160p</div>
              </a>
              <a class="movie-card" href="/dark-series-s01-s03/">
                <img src="https://img.example.com/dark.jpg" />
                <div class="movie-card-title">Dark</div>
                <div class="movie-card-meta">2017 • S01-S03</div>
              </a>
              <a class="movie-card" href="https://external.spam.com/ad/">
                <div class="movie-card-title">Spam</div>
              </a>
            </body></html>
        """.trimIndent()

        val items = FourKhdHubClient.parseSearch("https://4khdhub.one", html)
        assertEquals(2, items.size)
        assertEquals("4khd:/inception-2010-dual-audio/", items[0].id)
        assertEquals("movie", items[0].type)
        assertEquals("2010", items[0].year)

        assertEquals("4khd:/dark-series-s01-s03/", items[1].id)
        assertEquals("series", items[1].type)
        assertEquals(3, items[1].totalSeasons)
    }

    @Test
    fun `parseDetails extracts metadata genres cast and grouped seasons`() {
        val html = """
            <html>
              <head>
                <meta property="og:image" content="https://img.example.com/poster.jpg" />
              </head>
              <body>
                <h1>Breaking Bad (2008)</h1>
                <div class="content-section"><p class="mt-4">Chemistry teacher builds empire.</p></div>
                <span class="imdb-score">9.5</span>
                <div class="badge-outline"><a>Drama</a><a>Crime</a><a>HDR</a></div>
                <div class="metadata-item"><span class="metadata-label">Release:</span><span class="metadata-value">Jan 20, 2008</span></div>
                <div class="metadata-item"><span class="metadata-label">Director:</span><span class="metadata-value">Vince Gilligan</span></div>
                <div class="metadata-item"><span class="metadata-label">Stars:</span><span class="metadata-value">Bryan Cranston, Aaron Paul</span></div>
                <div id="episodes">
                  <div class="episode-download-item"><div class="episode-file-title">Breaking.Bad.S01E01.1080p.HEVC</div></div>
                  <div class="episode-download-item"><div class="episode-file-title">Breaking.Bad.S01E02.1080p.HEVC</div></div>
                  <div class="episode-download-item"><div class="episode-file-title">Breaking.Bad.S02E01.2160p.HEVC</div></div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val meta = FourKhdHubClient.parseDetails("4khd:/breaking-bad-series/", html)
        assertNotNull(meta)
        assertEquals("Breaking Bad", meta!!.name)
        assertEquals("series", meta.type)
        assertEquals("2008", meta.year)
        assertEquals("9.5", meta.imdbRating)
        assertEquals(listOf("Drama", "Crime"), meta.genres)
        assertEquals(listOf("Vince Gilligan"), meta.director)
        assertEquals(2, meta.cast.size)
        assertEquals(2, meta.totalSeasons)
        assertEquals(3, meta.totalEpisodes)
    }

    @Test
    fun `parseReleases skips archives filters episode detects languages and sorts highest resolution first`() {
        val html = """
            <html><body>
              <div id="episodes">
                <div class="episode-download-item">
                  <div class="episode-file-title">Show.S01E02.Season Pack.zip</div>
                  <a href="https://hubcloud.ist/drive/skipzip">HubCloud</a>
                </div>
                <div class="episode-download-item">
                  <div class="episode-file-title">Show.S01E01.1080p.mkv</div>
                  <a href="https://hubcloud.ist/drive/ep1">HubCloud</a>
                </div>
                <div class="episode-download-item">
                  <div class="episode-file-title">Show.S01E02.720p.x264.Hindi.English.mkv</div>
                  <span class="badge-size">900 MB</span>
                  <a href="https://hubcloud.ist/drive/720p">HubCloud</a>
                </div>
                <div class="episode-download-item">
                  <div class="episode-file-title">Show.S01E02.2160p.H.265.English.Hindi.mkv</div>
                  <span class="badge-size">4.2 GB</span>
                  <a href="https://hubcloud.ist/drive/2160p">HubCloud</a>
                  <a href="https://pixeldrain.com/u/XyZ99">Pixeldrain</a>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val releases = FourKhdHubClient.parseReleases(html, season = 1, episode = 2)
        assertEquals(2, releases.size)

        assertEquals("2160p", releases[0].quality)
        assertEquals("H.265", releases[0].codec)
        assertEquals("English, Hindi", releases[0].language)
        assertEquals(2, releases[0].mirrors.size)

        assertEquals("720p", releases[1].quality)
        assertEquals("H.264", releases[1].codec)
        assertEquals("Hindi, English", releases[1].language)
    }

    @Test
    fun `stripTrailingYear handles ASCII and multi-byte UTF-8 titles safely`() {
        assertEquals("Dune: Part Two", FourKhdHubClient.stripTrailingYear("Dune: Part Two (2024)"))
        assertEquals("মায়া", FourKhdHubClient.stripTrailingYear("মায়া (2023)"))
        assertEquals("Movie (Director Cut)", FourKhdHubClient.stripTrailingYear("Movie (Director Cut)"))
    }

    @Test
    fun `extractPixeldrainDirect builds api download URL`() {
        assertEquals(
            "https://pixeldrain.com/api/file/AbC123?download",
            FourKhdHubClient.extractPixeldrainDirect("https://pixeldrain.com/u/AbC123"),
        )
        assertEquals(
            "https://pixeldrain.com/api/file/Zz99?download",
            FourKhdHubClient.extractPixeldrainDirect("https://pixeldrain.com/api/file/Zz99"),
        )
        assertNull(FourKhdHubClient.extractPixeldrainDirect(""))
    }

    @Test
    fun `decodeRedirectorPayload decodes nested Base64 and ROT13 obfuscation`() {
        val targetUrl = "https://hubcloud.ist/drive/target123"
        val enc = Base64.getEncoder()
        val oVal = enc.encodeToString(targetUrl.toByteArray(StandardCharsets.UTF_8))
        val json = """{"o":"$oVal"}"""
        val b64Json = enc.encodeToString(json.toByteArray(StandardCharsets.UTF_8))
        val rotated = rot13(b64Json)
        val step1 = enc.encodeToString(rotated.toByteArray(StandardCharsets.UTF_8))
        val combined = enc.encodeToString(step1.toByteArray(StandardCharsets.UTF_8))

        val mid = combined.length / 2
        val html = "<script>s('o','${combined.substring(0, mid)}');s('o','${combined.substring(mid)}');</script>"
        val decoded = FourKhdHubClient.decodeRedirectorPayload(html)
        assertEquals(targetUrl, decoded)
    }

    @Test
    fun `parseHubCloudPage extracts Pixeldrain FSL and 10Gbps streams`() {
        val html = """
            <html><body>
              <div class="card-header">Inception.2010.2160p.HEVC.Hindi.English.mkv</div>
              <i id="size">8.5 GB</i>
              <div class="card-body">
                <h2><a class="btn" href="https://pixeldrain.com/u/Pd777">Pixeldrain Server</a></h2>
                <h2><a class="btn" href="https://fsl.cdn.example.com/inception.mkv">Download File [FSL Server]</a></h2>
                <h2><a class="btn" href="https://s3.cdn.example.com/inception.mkv">10Gbps S3 Server</a></h2>
              </div>
            </body></html>
        """.trimIndent()

        val streams = FourKhdHubClient.parseHubCloudPage(html)
        assertEquals(3, streams.size)
        assertEquals("https://pixeldrain.com/api/file/Pd777?download", streams[0].url)
        assertEquals("2160P", streams[0].quality)
        assertEquals("8.5 GB", streams[0].size)
        assertEquals("HEVC", streams[0].codec)
        assertTrue(streams[1].name.orEmpty().contains("FSL Server"))
        assertTrue(streams[2].name.orEmpty().contains("10Gbps Cloud"))
    }

    private fun rot13(s: String): String = buildString(s.length) {
        for (ch in s) {
            append(
                when (ch) {
                    in 'a'..'z' -> ('a'.code + (ch.code - 'a'.code + 13) % 26).toChar()
                    in 'A'..'Z' -> ('A'.code + (ch.code - 'A'.code + 13) % 26).toChar()
                    else -> ch
                }
            )
        }
    }
}
