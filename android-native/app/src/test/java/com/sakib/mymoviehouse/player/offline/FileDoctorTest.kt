package com.sakib.mymoviehouse.player.offline

import com.sakib.mymoviehouse.download.MediaContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileDoctorTest {
    @Test
    fun classifiesHtmlAndHlsAsBlocked() {
        val html = FileDoctor.analyzeBytes("<!doctype html><html>error</html>".toByteArray())
        val hls = FileDoctor.analyzeBytes("#EXTM3U\n#EXTINF:10,\na.ts\n".toByteArray())

        assertEquals(MediaContainer.HTML, html.kind)
        assertEquals(PlayableHint.BLOCKED, html.playableHint)
        assertEquals(false, shouldAttemptOfflinePlayback(html))
        assertEquals(MediaContainer.HLS, hls.kind)
        assertEquals(PlayableHint.BLOCKED, hls.playableHint)
        assertEquals(false, shouldAttemptOfflinePlayback(hls))
    }

    @Test
    fun classifiesJsonAsNotMedia() {
        val report = FileDoctor.analyzeBytes("{\"error\":\"denied\"}".toByteArray())
        assertEquals(MediaContainer.JSON, report.kind)
        assertEquals(PlayableHint.BLOCKED, report.playableHint)
    }

    @Test
    fun detectsMp4MoovAndMissingIndex() {
        val playable = FileDoctor.analyzeBytes(mp4Box("ftyp", byteArrayOf()) + mp4Box("moov", byteArrayOf()) + mp4Box("mdat", byteArrayOf(1, 2, 3)))
        val missingIndex = FileDoctor.analyzeBytes(mp4Box("ftyp", byteArrayOf()) + mp4Box("mdat", byteArrayOf(1, 2, 3)))

        assertEquals(MediaContainer.MP4, playable.kind)
        assertEquals(PlayableHint.OK, playable.playableHint)
        assertTrue(playable.containerDetails.any { it.startsWith("moov:") })
        assertEquals(PlayableHint.BLOCKED, missingIndex.playableHint)
        assertTrue(missingIndex.problems.any { it.message.contains("moov missing") })
    }

    @Test
    fun detectsAnMdatBoxShorterThanItsDeclaredSize() {
        val declaredMdat = byteArrayOf(0, 0, 0, 100, 'm'.code.toByte(), 'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 1, 2, 3)
        val report = FileDoctor.analyzeBytes(mp4Box("ftyp", byteArrayOf()) + mp4Box("moov", byteArrayOf()) + declaredMdat)

        assertEquals(PlayableHint.PARTIAL_OK, report.playableHint)
        assertTrue(report.problems.any { it.message == "mdat shorter than declared" })
    }

    @Test
    fun classifiesTruncatedMkvAsPartiallyPlayable() {
        val header = byteArrayOf(
            0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x80.toByte(),
            0x18, 0x53, 0x80.toByte(), 0x67, 0x40, 0x20,
        )
        val report = FileDoctor.analyzeBytes(header, expectedBytes = 48L)

        assertEquals(MediaContainer.MKV, report.kind)
        assertEquals(PlayableHint.PARTIAL_OK, report.playableHint)
        assertTrue(report.problems.any { it.message.contains("bytes missing") })
    }

    @Test
    fun detectsTransportStreamSyncPackets() {
        val bytes = ByteArray(188 * 3).also {
            it[0] = 0x47
            it[188] = 0x47
            it[376] = 0x47
        }
        assertEquals(MediaContainer.TS, FileDoctor.analyzeBytes(bytes).kind)
    }

    @Test
    fun choosesEngineOrderWithoutUncompiledMpv() {
        assertEquals(
            listOf(OfflineEngine.LIBVLC, OfflineEngine.MEDIA3),
            offlineEngineOrder(mpvAvailable = false, media3Available = true),
        )
        assertEquals(
            listOf(OfflineEngine.MPV, OfflineEngine.LIBVLC, OfflineEngine.MEDIA3),
            offlineEngineOrder(mpvAvailable = true, media3Available = true),
        )
    }

    @Test
    fun mapsBadgesAndPartialBanner() {
        val partial = FileDoctor.analyzeBytes(mp4Box("ftyp", byteArrayOf()) + mp4Box("moov", byteArrayOf()) + mp4Box("mdat", ByteArray(3)), expectedBytes = 40L)
        val broken = FileDoctor.analyzeBytes("<html>not video</html>".toByteArray())

        assertEquals(FileBadge.PARTIAL, fileBadge(partial))
        assertEquals("Partial file: 5 bytes missing - playback may stop early.", partialFileBanner(partial))
        assertEquals(FileBadge.BROKEN, fileBadge(broken))
        assertEquals("video/mp4", externalVideoMime(partial))
    }

    private fun mp4Box(type: String, payload: ByteArray): ByteArray {
        val body = if (type == "ftyp" && payload.size < 8) {
            byteArrayOf('i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 0, 0, 0, 0) + payload
        } else payload
        val size = body.size + 8
        return byteArrayOf(
            (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(),
            *type.toByteArray(Charsets.US_ASCII),
            *body,
        )
    }
}
