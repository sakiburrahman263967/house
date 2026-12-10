package com.sakib.mymoviehouse.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class Film1kExtractorTest {

    @Test
    fun `extractDirectSourcesFromHtml parses video and source tags`() {
        val html = """
            <html><body>
              <video poster="poster.jpg">
                <source src="https://cdn.examplePlayer.com/stream/movie_720p.mp4" type="video/mp4" label="720p" />
                <source data-src="//hls.examplePlayer.com/live/master.m3u8" type="application/x-mpegURL" />
              </video>
            </body></html>
        """.trimIndent()

        val found = Film1kExtractor.extractDirectSourcesFromHtml(html, "https://embed.example.com/v/1")
        assertEquals(2, found.size)
        assertTrue(found.any { it.type == Film1kSourceType.DIRECT_MP4 && it.url == "https://cdn.examplePlayer.com/stream/movie_720p.mp4" })
        assertTrue(found.any { it.type == Film1kSourceType.HLS_M3U8 && it.url == "https://hls.examplePlayer.com/live/master.m3u8" })
    }

    @Test
    fun `extractDirectSourcesFromHtml parses inline js file src and sources fields while skipping ads`() {
        val html = """
            <script>
              var adCfg = { file: "https://cdn.exoclick.com/ad_preroll.mp4" };
              var playerCfg = {
                file: "https:\/\/media.goodhost.net\/v\/1080p_video.mp4?tok=1",
                hls: "https://media.goodhost.net/v/index.m3u8"
              };
            </script>
        """.trimIndent()

        val found = Film1kExtractor.extractDirectSourcesFromHtml(html, "https://goodhost.net/e/abc")
        assertFalse(found.any { it.url.contains("exoclick.com") })
        assertTrue(found.any { it.type == Film1kSourceType.DIRECT_MP4 && it.url == "https://media.goodhost.net/v/1080p_video.mp4?tok=1" })
        assertTrue(found.any { it.type == Film1kSourceType.HLS_M3U8 && it.url == "https://media.goodhost.net/v/index.m3u8" })
    }

    @Test
    fun `extractDirectSourcesFromHtml decodes base64 atob payloads`() {
        val hiddenScript = """var stream = { file: "https://video.examplecdn.org/hls/1080/playlist.m3u8" };"""
        val b64 = Base64.getEncoder().encodeToString(hiddenScript.toByteArray(StandardCharsets.UTF_8))
        val html = """<script>eval(atob("$b64"));</script>"""

        val found = Film1kExtractor.extractDirectSourcesFromHtml(html, "https://embed.site/e/99")
        assertEquals(1, found.size)
        assertEquals(Film1kSourceType.HLS_M3U8, found[0].type)
        assertEquals("https://video.examplecdn.org/hls/1080/playlist.m3u8", found[0].url)
    }

    @Test
    fun `extractDirectSourcesFromHtml parses jwplayer plyr and videojs json setups`() {
        val html = """
            <script>
              jwplayer("player").setup({
                "sources": [
                  { "file": "https://cdn1.example.org/movie_1080.mp4", "label": "1080p" },
                  { "file": "https://cdn1.example.org/movie_master.m3u8", "type": "hls" }
                ]
              });
            </script>
        """.trimIndent()

        val found = Film1kExtractor.extractDirectSourcesFromHtml(html, "https://cdn1.example.org/embed")
        assertEquals(2, found.size)
        assertEquals("1080p", found.first { it.type == Film1kSourceType.DIRECT_MP4 }.quality)
    }

    @Test
    fun `extractDirectSourcesFromHtml unpacks dean edwards packed eval function js`() {
        val html = """
            <script type="text/javascript">
            eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('2 1={0:"3://4.5.6/7/8.9"};',10,10,'file|cfg|var|https|cdn|packhost|com|v|stream|m3u8'.split('|'),0,{}))
            </script>
        """.trimIndent()

        val found = Film1kExtractor.extractDirectSourcesFromHtml(html, "https://packhost.com/e/1")
        assertEquals(1, found.size)
        assertEquals(Film1kSourceType.HLS_M3U8, found[0].type)
        assertEquals("https://cdn.packhost.com/v/stream.m3u8", found[0].url)
    }

    @Test
    fun `extractForPage follows 3-hop embed chain with referer headers and sorts Direct before HLS before Embed`() = runBlocking {
        val requestedHeaders = mutableMapOf<String, Map<String, String>>()

        val report = Film1kExtractor.extractForPage(
            pageUrl = "https://www.film1k.com/sample-movie/",
            movieTitle = "Sample Movie",
            fetcher = { url, headers ->
                requestedHeaders[url] = headers
                when (url) {
                    "https://www.film1k.com/sample-movie/" -> Film1kExtractor.HttpResponseData(
                        statusCode = 200,
                        finalUrl = url,
                        body = """
                            <article>
                              <iframe src="https://ads.popads.net/banner"></iframe>
                              <iframe data-litespeed-src="https://mirror-hop1.example/v/abc"></iframe>
                            </article>
                        """.trimIndent(),
                    )
                    "https://mirror-hop1.example/v/abc" -> Film1kExtractor.HttpResponseData(
                        statusCode = 200,
                        finalUrl = url,
                        body = """<iframe src="//player-hop2.example/embed/xyz"></iframe>""",
                    )
                    "https://player-hop2.example/embed/xyz" -> Film1kExtractor.HttpResponseData(
                        statusCode = 200,
                        finalUrl = url,
                        body = """
                            <script>
                              var jw = { sources: [
                                { file: "https://media.example.cdn/hls/video.m3u8" },
                                { file: "https://media.example.cdn/dl/video_720p.mp4" }
                              ]};
                            </script>
                        """.trimIndent(),
                    )
                    else -> Film1kExtractor.HttpResponseData(404, url, null)
                }
            },
        )

        assertEquals(null, report.failureReason)
        assertEquals("https://www.film1k.com/sample-movie/", requestedHeaders["https://mirror-hop1.example/v/abc"]?.get("Referer"))
        assertEquals("https://mirror-hop1.example/v/abc", requestedHeaders["https://player-hop2.example/embed/xyz"]?.get("Referer"))

        val resolved = report.streams.mapNotNull { StreamUrlResolver.resolve(it) }
        val sorted = StreamUrlResolver.sortStreamsForResourceBox(resolved)
        assertTrue(sorted.size >= 3)
        // Group all Film1K streams under "Film1K"
        assertTrue(sorted.all { it.addonLabel == "Film1K" })
        // Order: Direct MP4 first, HLS second, Embed last
        assertFalse(sorted[0].isHls || sorted[0].isEmbed)
        assertTrue(sorted[0].isDownloadable)
        assertTrue(sorted[1].isHls)
        assertFalse(sorted[1].isDownloadable)
        assertNotNull(sorted[1].downloadDisabledReason)
        assertTrue(sorted.last().isEmbed)
        assertFalse(sorted.last().isDownloadable)
        assertNotNull(sorted.last().downloadDisabledReason)
    }

    @Test
    fun `extractForPage reports failure reason when page has no playable source`() = runBlocking {
        val report = Film1kExtractor.extractForPage(
            pageUrl = "https://www.film1k.com/empty-post/",
            movieTitle = "Empty Post",
            fetcher = { url, _ ->
                Film1kExtractor.HttpResponseData(
                    statusCode = 200,
                    finalUrl = url,
                    body = "<html><body><p>Nothing here</p></body></html>",
                )
            },
        )

        assertTrue(report.streams.isEmpty())
        assertEquals("No playable source found on the page", report.failureReason)
    }

    @Test
    fun `AdBlockHostList identifies ad domains and validates same host checks`() {
        assertTrue(AdBlockHostList.isAdOrTrackerUrl("https://cdn.exoclick.com/pop.js"))
        assertTrue(AdBlockHostList.isAdOrTrackerUrl("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertFalse(AdBlockHostList.isAdOrTrackerUrl("https://film1k.xyz/e/abc123"))
        assertTrue(AdBlockHostList.isSameOrSubdomain("https://cdn.film1k.xyz/e/abc", "https://film1k.xyz/play"))
        assertFalse(AdBlockHostList.isSameOrSubdomain("https://badredirect.com/offer", "https://film1k.xyz/play"))
    }

    @Test
    fun `extractDirectSourcesFromHtml handles download anchors and mime-hinted JSON without literal extensions`() {
        val html = """
            <html><body>
              <a href="https://dl.example.com/get/video_1080p.mp4?token=abc" download>Download 1080p</a>
              <script>
                player.setup({
                  "sources": [
                    { "url": "https://cdn.example.net/stream/token999", "type": "application/x-mpegURL", "label": "HD" },
                    { "url": "https://cdn.example.net/dl/file888", "mime": "video/mp4", "label": "720p" }
                  ]
                });
              </script>
            </body></html>
        """.trimIndent()

        val found = Film1kExtractor.extractDirectSourcesFromHtml(html, "https://embed.example.net/e/1")
        assertTrue(found.any { it.type == Film1kSourceType.DIRECT_MP4 && it.url == "https://dl.example.com/get/video_1080p.mp4?token=abc" })
        assertTrue(found.any { it.type == Film1kSourceType.HLS_M3U8 && it.url == "https://cdn.example.net/stream/token999" })
        assertTrue(found.any { it.type == Film1kSourceType.DIRECT_MP4 && it.url == "https://cdn.example.net/dl/file888" })
    }

    @Test
    fun `extractForPage uses webViewSniffer when embed hops contain no direct HTTP sources`() = runBlocking {
        val report = Film1kExtractor.extractForPage(
            pageUrl = "https://www.film1k.com/js-protected-post/",
            movieTitle = "JS Protected Movie",
            fetcher = { url, _ ->
                when (url) {
                    "https://www.film1k.com/js-protected-post/" -> Film1kExtractor.HttpResponseData(
                        statusCode = 200,
                        finalUrl = url,
                        body = """<iframe src="https://lulustream.com/e/xyz999"></iframe>""",
                    )
                    else -> Film1kExtractor.HttpResponseData(
                        statusCode = 200,
                        finalUrl = url,
                        body = "<html><body><div id='player'></div></body></html>",
                    )
                }
            },
            webViewSniffer = { embedUrl, _ ->
                if (embedUrl == "https://lulustream.com/e/xyz999") {
                    listOf(
                        WebViewExtractedLink(
                            url = "https://cdn.lulustream.com/hls/master.m3u8",
                            referer = embedUrl,
                        )
                    )
                } else emptyList()
            },
        )

        assertEquals(null, report.failureReason)
        assertTrue(report.resolverSteps.contains("webview_sniff"))
        val resolved = report.streams.mapNotNull { StreamUrlResolver.resolve(it) }
        val sorted = StreamUrlResolver.sortStreamsForResourceBox(resolved)
        assertEquals("https://cdn.lulustream.com/hls/master.m3u8", sorted.first().playableUrl)
        assertTrue(sorted.first().isHls)
        assertFalse(sorted.first().isEmbed)
    }
}
