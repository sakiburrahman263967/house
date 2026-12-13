package com.sakib.mymoviehouse.embed

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedResolverCoreTest {
    @Test fun mapsEveryCaptureFailureSignal() {
        assertSame(ResolveFailure.Drm, failureFor(CaptureSignal.DRM))
        assertSame(ResolveFailure.CaptchaOrBotCheck, failureFor(CaptureSignal.CAPTCHA))
        assertSame(ResolveFailure.BlobOnly, failureFor(CaptureSignal.BLOB))
        assertSame(ResolveFailure.Timeout, failureFor(CaptureSignal.TIMEOUT))
        assertSame(ResolveFailure.NetworkError, failureFor(CaptureSignal.NETWORK))
        assertSame(ResolveFailure.NoMediaFound, failureFor(CaptureSignal.NONE))
        assertNull(failureFor(CaptureSignal.MEDIA))
    }

    @Test fun classifiesMediaAndKeepsRealQuery() {
        assertEquals(MediaKind.HLS, classifyMedia("https://cdn.test/master.m3u8?token=t"))
        assertEquals(MediaKind.DASH, classifyMedia("https://cdn.test/manifest", "application/dash+xml"))
        assertNull(classifyMedia("https://site.test/watch", "text/html"))
        val actual = "https://cdn.test/master.m3u8?token=secret&expires=123"
        assertEquals(actual, ResolvedMedia(actual, MediaKind.HLS, emptyMap()).mediaUrl)
        assertEquals("https://cdn.test/master.m3u8", normalizedCacheKey(actual))
    }

    @Test fun cacheHonorsTtlAndForbiddenInvalidation() {
        var now = 100L
        val cache = ResolverCache { now }
        val media = ResolvedMedia("https://cdn.test/a.mp4?token=x", MediaKind.MP4, emptyMap(), ttlMs = 10)
        cache.put("https://site.test/watch?token=x", media)
        assertEquals(media, cache.get("https://site.test/watch?token=y"))
        now = 111L
        assertNull(cache.get("https://site.test/watch?token=y"))
        cache.put("https://site.test/watch", media)
        cache.invalidate("https://site.test/watch", 403)
        assertNull(cache.get("https://site.test/watch"))
    }

    @Test fun resolutionStagesStopAtFirstSuccess() = runBlocking {
        val calls = mutableListOf<String>()
        val htmlMedia = ResolvedMedia("https://cdn.test/page.m3u8?token=x", MediaKind.HLS, emptyMap())
        val resolved = resolveStages(
            direct = { calls += "direct"; null },
            html = { calls += "html"; htmlMedia },
            webview = { calls += "webview"; null },
        )
        assertEquals(htmlMedia, resolved)
        assertEquals(listOf("direct", "html"), calls)
    }

    @Test fun directSuccessSkipsLaterStages() = runBlocking {
        val calls = mutableListOf<String>()
        val direct = ResolvedMedia("https://cdn.test/a.mp4", MediaKind.MP4, emptyMap())
        assertEquals(direct, resolveStages({ calls += "direct"; direct }, { calls += "html"; null }, { calls += "webview"; null }))
        assertEquals(listOf("direct"), calls)
    }

    @Test fun webViewRunsLastAndAllEmptyReturnsNull() = runBlocking {
        val calls = mutableListOf<String>()
        val fallback = ResolvedMedia("https://cdn.test/fallback.m3u8", MediaKind.HLS, emptyMap())
        assertEquals(fallback, resolveStages({ calls += "direct"; null }, { calls += "html"; null }, { calls += "webview"; fallback }))
        assertEquals(listOf("direct", "html", "webview"), calls)
        assertTrue(resolveStages({ null }, { null }, { null }) == null)
    }
}
