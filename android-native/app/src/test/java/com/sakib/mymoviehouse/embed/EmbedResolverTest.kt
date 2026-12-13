package com.sakib.mymoviehouse.embed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedResolverTest {
    @Test fun classifiesMediaByExtensionAndContentType() {
        assertEquals(MediaKind.HLS, EmbedResolver.kindFor("https://cdn.test/master.m3u8?token=a"))
        assertEquals(MediaKind.MKV, EmbedResolver.kindFor("https://cdn.test/movie.mkv"))
        assertEquals(MediaKind.DASH, EmbedResolver.kindFor("https://cdn.test/manifest", "application/dash+xml"))
        assertNull(EmbedResolver.kindFor("https://site.test/watch", "text/html"))
    }

    @Test fun normalizedKeyDoesNotChangeTheRealMediaUrl() {
        val realUrl = "https://cdn.test/master.m3u8?token=secret&expires=123"
        assertEquals("https://cdn.test/master.m3u8", EmbedResolver.normalize(realUrl))
        assertEquals(realUrl, ResolvedMedia(realUrl, MediaKind.HLS, emptyMap()).mediaUrl)
    }

    @Test fun tokenInsensitiveKeysKeepOtherQueryParameters() {
        assertEquals(EmbedResolver.normalize("https://site.test/watch?id=1&token=a"), EmbedResolver.normalize("https://site.test/watch?token=b&id=1"))
        assertTrue(EmbedResolver.normalize("https://site.test/watch?id=1") != EmbedResolver.normalize("https://site.test/watch?id=2"))
    }
}
