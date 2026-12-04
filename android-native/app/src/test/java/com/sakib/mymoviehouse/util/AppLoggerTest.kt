package com.sakib.mymoviehouse.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLoggerTest {

    @Test
    fun maskUrlStripsPathCredentialsAndTokens() {
        val url = "https://user:secretpass@cdn.example.com:8443/videos/movie.mkv?token=abc123xyz&api_key=mykey#frag"
        assertEquals("https://cdn.example.com:8443", AppLogger.maskUrl(url))
    }

    @Test
    fun maskTextMasksTokensHeadersAndEmbeddedUrls() {
        val raw = "GET https://api.example.com/v1/stream?token=supersecret with Authorization: Bearer eyJhbGciOiJ and api_key=12345"
        val masked = AppLogger.maskText(raw)
        assertFalse(masked.contains("supersecret"))
        assertFalse(masked.contains("eyJhbGciOiJ"))
        assertFalse(masked.contains("12345"))
        assertTrue(masked.contains("https://api.example.com"))
    }

    @Test
    fun maskHeadersRedactsSensitiveValues() {
        val masked = AppLogger.maskHeaders(
            mapOf(
                "X-Emby-Token" to "secret-emby-token-999",
                "Authorization" to "Bearer jwt-token-123",
                "User-Agent" to "MyMovieHouse/2.0",
            )
        )
        assertFalse(masked.contains("secret-emby-token-999"))
        assertFalse(masked.contains("jwt-token-123"))
        assertTrue(masked.contains("X-Emby-Token=***"))
        assertTrue(masked.contains("Authorization=***"))
        assertTrue(masked.contains("User-Agent=MyMovieHouse/2.0"))
    }
}
