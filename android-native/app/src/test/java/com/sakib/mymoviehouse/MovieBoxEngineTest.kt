package com.sakib.mymoviehouse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import com.sakib.mymoviehouse.data.remote.MovieBoxDramachiClient

class MovieBoxEngineTest {

    @Test
    fun `generateXClientBuild produces deterministic stamp and md5 hash`() {
        val tsMs = 1733891234567L
        val tag = MovieBoxDramachiClient.generateXClientBuild(tsMs, randSuffix = 42)
        val parts = tag.split(".")
        assertEquals(2, parts.size)
        assertEquals("173389123456700042", parts[0])

        val expectedHash = MessageDigest.getInstance("MD5")
            .digest("03d4b741632d136bc23e2de4c6adcdb7712f1980b619c183221801730bbd0410oneroom173389123456700042".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { String.format(Locale.US, "%02x", it) }
        assertEquals(expectedHash, parts[1])
    }

    @Test
    fun `generateXClientToken reverses timestamp before hashing`() {
        val ts = 1733891234567L
        val token = MovieBoxDramachiClient.generateXClientToken(ts)
        val parts = token.split(",")
        assertEquals(2, parts.size)
        assertEquals(ts.toString(), parts[0])
        assertEquals(32, parts[1].length)
    }

    @Test
    fun `generateXTrSignature produces expected ts version and base64 hmac`() {
        val sig = MovieBoxDramachiClient.generateXTrSignature(
            method = "POST",
            accept = "application/json",
            contentType = "application/json",
            rawUrl = "https://api6.aoneroom.com/wefeed-mobile-bff/subject-api/search/v2?b=2&a=1",
            body = """{"keyword":"inception"}""",
            ts = 1733891234567L,
        )
        val parts = sig.split("|")
        assertEquals(3, parts.size)
        assertEquals("1733891234567", parts[0])
        assertEquals("2", parts[1])
        assertTrue(Base64.getDecoder().decode(parts[2]).size == 16)
    }

    @Test
    fun `parseJwtClaims extracts numeric and string userId and exp`() {
        val header = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"HS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"userId":987654,"exp":1893456000}""".toByteArray())
        val jwt = "$header.$payload.fakesig"

        val claims = MovieBoxDramachiClient.parseJwtClaims(jwt)
        assertEquals("987654", claims.userId)
        assertEquals(1893456000L, claims.expiresAt)

        val fallbackPayload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"visitor-abc"}""".toByteArray())
        val fallbackClaims = MovieBoxDramachiClient.parseJwtClaims("$header.$fallbackPayload.sig")
        assertEquals("visitor-abc", fallbackClaims.userId)
        assertNull(fallbackClaims.expiresAt)
    }

    @Test
    fun `cleanMovieBoxTitle strips dub tags brackets resolution and seasons while keeping year`() {
        assertEquals("Inception (2024)", MovieBoxDramachiClient.cleanMovieBoxTitle("[Hindi Dub] Inception (2024)"))
        assertEquals("Movie", MovieBoxDramachiClient.cleanMovieBoxTitle("[1080p] Movie - Multi Audio [HQ]"))
        assertEquals("Show", MovieBoxDramachiClient.cleanMovieBoxTitle("Show S01"))
        assertEquals("Film", MovieBoxDramachiClient.cleanMovieBoxTitle("Film_1080P"))
    }

    @Test
    fun `resolutionFromSourceLink and deprecation notice checks behave accurately`() {
        assertEquals(1080, MovieBoxDramachiClient.resolutionFromSourceLink("https://cdn.example.com/v/movie_1080p.mp4"))
        assertEquals(2160, MovieBoxDramachiClient.resolutionFromSourceLink("https://cdn.example.com/v/movie-2160P.mkv"))
        assertNull(MovieBoxDramachiClient.resolutionFromSourceLink("https://cdn.example.com/v/stream.mp4"))

        assertTrue(MovieBoxDramachiClient.isDeprecationNoticeUrl("https://cdn.example.com/notice.mp4"))
        assertTrue(MovieBoxDramachiClient.isDeprecationNoticeUrl("https://macdn.aoneroom.com/other/deprecated.mp4"))
        assertFalse(MovieBoxDramachiClient.isDeprecationNoticeUrl("https://valiw.hakunaymatata.com/media/1080p.mp4"))
    }

    @Test
    fun `resolveDashManifestFromPolicy extracts dash index mpd from urlprefix and CloudFront-Policy`() {
        val rawUrlPrefix = "https://cdn.aoneroom.com/dash/12345/*"
        val encodedPrefix = Base64.getUrlEncoder().withoutPadding().encodeToString(rawUrlPrefix.toByteArray(StandardCharsets.UTF_8))
        val urlPrefixCookie = "urlprefix=$encodedPrefix:Expires=1890000000"
        assertEquals("https://cdn.aoneroom.com/dash/12345/index.mpd", MovieBoxDramachiClient.resolveDashManifestFromPolicy(urlPrefixCookie))

        val policyJson = """{"Statement":[{"Resource":"https://cdn.aoneroom.com/dash/999/*"}]}"""
        val encodedPolicy = Base64.getEncoder().encodeToString(policyJson.toByteArray(StandardCharsets.UTF_8))
        val cfCookie = "CloudFront-Policy=$encodedPolicy; CloudFront-Signature=abc"
        val resolved = MovieBoxDramachiClient.resolveDashManifestFromPolicy(cfCookie)
        assertNotNull(resolved)
        assertEquals("https://cdn.aoneroom.com/dash/999/index.mpd", resolved)
    }
}
