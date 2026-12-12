package com.sakib.mymoviehouse.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnifferMediaTypesTest {
    @Test
    fun `recognizes direct video and audio links with query strings`() {
        assertTrue(SnifferMediaTypes.isMediaUrl("https://cdn.example/video.mp4?token=abc"))
        assertTrue(SnifferMediaTypes.isMediaUrl("https://cdn.example/live.m3u8?key=abc"))
        assertTrue(SnifferMediaTypes.isMediaUrl("https://cdn.example/audio.m4a"))
        assertFalse(SnifferMediaTypes.isMediaUrl("https://site.example/watch/video"))
    }

    @Test
    fun `identifies HLS and displays recognizable media types`() {
        assertTrue(SnifferMediaTypes.isHlsUrl("https://cdn.example/master.m3u8?token=x"))
        assertEquals("MP4 video", SnifferMediaTypes.typeLabel("https://cdn.example/movie.mp4"))
        assertEquals("MP3 audio", SnifferMediaTypes.typeLabel("https://cdn.example/music.mp3"))
    }
}
