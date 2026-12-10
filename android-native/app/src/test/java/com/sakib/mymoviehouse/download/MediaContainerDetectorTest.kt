package com.sakib.mymoviehouse.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaContainerDetectorTest {

    @Test
    fun `detects video and image magic bytes accurately`() {
        val mp4 = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        val mov = byteArrayOf(0x00, 0x00, 0x00, 0x14, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'q'.code.toByte(), 't'.code.toByte(), ' '.code.toByte(), ' '.code.toByte())
        val mkv = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x01, 0x00, 0x00, 0x00)
        val webm = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + "matroskawebm".toByteArray()
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val avi = "RIFF\u0000\u0000\u0000\u0000AVI ".toByteArray(Charsets.US_ASCII)

        assertEquals(MediaContainer.MP4, MediaContainerDetector.detectFromBytes(mp4))
        assertEquals(MediaContainer.MOV, MediaContainerDetector.detectFromBytes(mov))
        assertEquals(MediaContainer.MKV, MediaContainerDetector.detectFromBytes(mkv))
        assertEquals(MediaContainer.WEBM, MediaContainerDetector.detectFromBytes(webm))
        assertEquals(MediaContainer.JPEG, MediaContainerDetector.detectFromBytes(jpg))
        assertEquals(MediaContainer.PNG, MediaContainerDetector.detectFromBytes(png))
        assertEquals(MediaContainer.AVI, MediaContainerDetector.detectFromBytes(avi))
    }

    @Test
    fun `detects mpeg ts sync packets beyond first 512 bytes`() {
        val ts = ByteArray(1024)
        ts[600] = 0x47
        ts[600 + 188] = 0x47
        ts[600 + 376] = 0x47

        assertEquals(MediaContainer.TS, MediaContainerDetector.detectFromBytes(ts))
    }

    @Test
    fun `detects html hls and json error payloads including utf8 bom`() {
        val html = "\uFEFF<!DOCTYPE html><html><body>Access Denied</body></html>".toByteArray()
        val hls = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nseg.m3u8".toByteArray()
        val json = """{"error":"expired token","code":403}""".toByteArray()

        assertEquals(MediaContainer.HTML, MediaContainerDetector.detectFromBytes(html))
        assertEquals(MediaContainer.HLS, MediaContainerDetector.detectFromBytes(hls))
        assertEquals(MediaContainer.JSON, MediaContainerDetector.detectFromBytes(json))
    }

    @Test
    fun `normalizes extension and mime type to match real container`() {
        assertEquals(
            "The_Magicians_S1E1_1080P.mkv",
            MediaContainerDetector.normalizeFileNameExtension("The_Magicians_S1E1_1080P.mp4", MediaContainer.MKV),
        )
        assertEquals(
            "clip.jpg",
            MediaContainerDetector.normalizeFileNameExtension("clip.mp4", MediaContainer.JPEG),
        )
        assertEquals("video/x-matroska", MediaContainerDetector.mimeTypeForFileName("show.mkv"))
        assertEquals("video/mp4", MediaContainerDetector.mimeTypeForFileName("show.mp4"))
        assertEquals("image/jpeg", MediaContainerDetector.mimeTypeForFileName("thumb.jpg"))
    }

    @Test
    fun `validateCompletion enforces integrity container type and clear messages`() {
        val htmlRes = MediaContainerDetector.validateCompletion(
            actualBytes = 4096L,
            expectedTotalBytes = 4096L,
            detected = MediaContainer.HTML,
            durationMs = null,
            isImage = false,
        )
        assertFalse(htmlRes.valid)
        assertEquals("Page, not a video file", htmlRes.failureReason)

        val hlsRes = MediaContainerDetector.validateCompletion(
            actualBytes = 512L,
            expectedTotalBytes = 512L,
            detected = MediaContainer.HLS,
            durationMs = null,
            isImage = false,
        )
        assertFalse(hlsRes.valid)
        assertEquals("Streaming only - not downloadable", hlsRes.failureReason)

        val truncated = MediaContainerDetector.validateCompletion(
            actualBytes = 500_000L,
            expectedTotalBytes = 1_000_000L,
            detected = MediaContainer.MP4,
            durationMs = 120_000L,
            isImage = false,
        )
        assertFalse(truncated.valid)

        val imgAsVideo = MediaContainerDetector.validateCompletion(
            actualBytes = 120_000L,
            expectedTotalBytes = 120_000L,
            detected = MediaContainer.JPEG,
            durationMs = null,
            isImage = false,
        )
        assertFalse(imgAsVideo.valid)

        val validMp4 = MediaContainerDetector.validateCompletion(
            actualBytes = 250_000_000L,
            expectedTotalBytes = 250_000_000L,
            detected = MediaContainer.MP4,
            durationMs = 2_400_000L,
            isImage = false,
        )
        assertTrue(validMp4.valid)

        val validImg = MediaContainerDetector.validateCompletion(
            actualBytes = 120_000L,
            expectedTotalBytes = 120_000L,
            detected = MediaContainer.JPEG,
            durationMs = null,
            isImage = true,
        )
        assertTrue(validImg.valid)

        val dashBytes = """<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011"></MPD>""".toByteArray()
        assertEquals(MediaContainer.DASH, MediaContainerDetector.detectFromBytes(dashBytes))

        val plainTextBytes = "Service temporarily unavailable or access denied by CDN".toByteArray()
        assertEquals(MediaContainer.TEXT, MediaContainerDetector.detectFromBytes(plainTextBytes))
    }

    @Test
    fun `validateCompletion allows 0s header duration when playable tracks exist`() {
        val noTracks = MediaContainerDetector.validateCompletion(
            actualBytes = 14_800_000L,
            expectedTotalBytes = 14_800_000L,
            detected = MediaContainer.MP4,
            durationMs = 0L,
            isImage = false,
            hasPlayableTracks = false,
        )
        assertFalse(noTracks.valid)
        assertEquals("File is not a valid video (0s duration)", noTracks.failureReason)

        val validClip = MediaContainerDetector.validateCompletion(
            actualBytes = 14_800_000L,
            expectedTotalBytes = 14_800_000L,
            detected = MediaContainer.MP4,
            durationMs = 0L,
            isImage = false,
            hasPlayableTracks = true,
        )
        assertTrue(validClip.valid)
    }
}
