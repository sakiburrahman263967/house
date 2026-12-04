package com.sakib.mymoviehouse.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTrailerFallbackTest {

    @Test
    fun `isFatalYouTubeEmbedError flags embed blocked codes 100 101 150 152 153`() {
        listOf(100, 101, 150, 152, 153).forEach { code ->
            assertTrue("Expected fatal classification for code $code", isFatalYouTubeEmbedError(code))
        }
        assertFalse(isFatalYouTubeEmbedError(2))
        assertFalse(isFatalYouTubeEmbedError(5))
    }

    @Test
    fun `describeYouTubeError maps all documented iframe api codes`() {
        assertEquals("invalid_param(2)", describeYouTubeError(2))
        assertEquals("html5_error(5)", describeYouTubeError(5))
        assertEquals("not_found_private(100)", describeYouTubeError(100))
        assertEquals("embed_blocked(101)", describeYouTubeError(101))
        assertEquals("embed_blocked(150)", describeYouTubeError(150))
        assertEquals("embed_restricted(152)", describeYouTubeError(152))
        assertEquals("player_config_error(153)", describeYouTubeError(153))
    }

    @Test
    fun `buildYouTubeEmbedHtml sanitizes video id and respects startMuted flag`() {
        val mutedHtml = buildYouTubeEmbedHtml("dQw4w9WgXcQ", startMuted = true)
        assertTrue(mutedHtml.contains("videoId: 'dQw4w9WgXcQ'"))
        assertTrue(mutedHtml.contains("var startMuted = 1;"))
        assertTrue(mutedHtml.contains("onTrailerErrorCode(code, 'yt_onError')"))
        assertTrue(mutedHtml.contains("playing/muted"))

        val unmutedHtml = buildYouTubeEmbedHtml("dQw4w9WgXcQ&evil=1", startMuted = false)
        assertTrue(unmutedHtml.contains("videoId: 'dQw4w9WgXcQevil1'"))
        assertTrue(unmutedHtml.contains("var startMuted = 0;"))
        assertTrue(unmutedHtml.contains("playing/unmuted"))
    }
}
