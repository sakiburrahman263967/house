package com.sakib.mymoviehouse.update

import com.sakib.mymoviehouse.data.remote.IptvClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLogicTest {

    private val arm64Asset = ReleaseAsset(
        name = "app-arm64-v8a-release.apk",
        downloadUrl = "https://github.com/sakiburrahman263967/house/releases/download/v2.0.159/app-arm64-v8a-release.apk",
        sizeBytes = 28_755_507L,
    )

    private val arm32Asset = ReleaseAsset(
        name = "app-armeabi-v7a-release.apk",
        downloadUrl = "https://github.com/sakiburrahman263967/house/releases/download/v2.0.159/app-armeabi-v7a-release.apk",
        sizeBytes = 27_164_881L,
    )

    private val universalAsset = ReleaseAsset(
        name = "app-universal-release.apk",
        downloadUrl = "https://github.com/sakiburrahman263967/house/releases/download/v2.0.159/app-universal-release.apk",
        sizeBytes = 50_000_000L,
    )

    @Test
    fun `parseVersion strips optional leading v or V and rejects malformed tags`() {
        assertEquals(AppVersion(2, 0, 159), AppUpdateLogic.parseVersion("v2.0.159"))
        assertEquals(AppVersion(2, 0, 159), AppUpdateLogic.parseVersion("V2.0.159"))
        assertEquals(AppVersion(2, 0, 1), AppUpdateLogic.parseVersion("  2.0.1  "))
        assertEquals(AppVersion(0, 0, 0), AppUpdateLogic.parseVersion("0.0.0"))
        assertEquals("2.0.159", AppVersion(2, 0, 159).toDisplayString())

        val malformed = listOf(
            null,
            "",
            "   ",
            "latest",
            "v",
            "v2.0",
            "2.0.1-beta",
            "vv2.0.159",
            "v2.0.abc",
            "v2.0.-1",
            "2.0.1.0",
            "2.0.99999999999999999999",
        )
        for (raw in malformed) {
            assertNull("Expected null for '$raw'", AppUpdateLogic.parseVersion(raw))
        }
    }

    @Test
    fun `isNewerVersion returns true only when remote is strictly newer`() {
        // Newer
        assertTrue(AppUpdateLogic.isNewerVersion("v2.0.159", "2.0.158"))
        assertTrue(AppUpdateLogic.isNewerVersion("2.0.159", "v2.0.158"))
        assertTrue(AppUpdateLogic.isNewerVersion("V2.0.10", "2.0.9"))
        assertTrue(AppUpdateLogic.isNewerVersion("v2.1.0", "2.0.999"))
        assertTrue(AppUpdateLogic.isNewerVersion("v3.0.0", "2.9.9"))

        // Equal
        assertFalse(AppUpdateLogic.isNewerVersion("v2.0.158", "2.0.158"))
        assertFalse(AppUpdateLogic.isNewerVersion("2.0.158", "v2.0.158"))
        assertFalse(AppUpdateLogic.isNewerVersion("V2.0.158", "2.0.158"))

        // Older
        assertFalse(AppUpdateLogic.isNewerVersion("v2.0.157", "2.0.158"))
        assertFalse(AppUpdateLogic.isNewerVersion("v2.0.9", "2.0.10"))
        assertFalse(AppUpdateLogic.isNewerVersion("v1.9.999", "2.0.0"))

        // Malformed remote or installed version
        assertFalse(AppUpdateLogic.isNewerVersion("latest", "2.0.1"))
        assertFalse(AppUpdateLogic.isNewerVersion("", "2.0.1"))
        assertFalse(AppUpdateLogic.isNewerVersion(null, "2.0.1"))
        assertFalse(AppUpdateLogic.isNewerVersion("v2.0.159-rc1", "2.0.1"))
        assertFalse(AppUpdateLogic.isNewerVersion("v2.0.159", ""))
        assertFalse(AppUpdateLogic.isNewerVersion("v2.0.159", null))
        assertFalse(AppUpdateLogic.isNewerVersion("v2.0.159", "dev"))
    }

    @Test
    fun `selectApkAsset prefers arm64-v8a and falls back to armeabi-v7a`() {
        val assets = listOf(arm32Asset, arm64Asset)

        assertEquals(
            arm64Asset,
            AppUpdateLogic.selectApkAsset(assets, arrayOf("arm64-v8a", "armeabi-v7a")),
        )
        assertEquals(
            arm64Asset,
            AppUpdateLogic.selectApkAsset(assets, arrayOf("armeabi-v7a", "arm64-v8a")),
        )
        assertEquals(
            arm32Asset,
            AppUpdateLogic.selectApkAsset(listOf(arm32Asset), arrayOf("arm64-v8a", "armeabi-v7a")),
        )
        assertEquals(
            arm32Asset,
            AppUpdateLogic.selectApkAsset(assets, arrayOf("armeabi-v7a")),
        )
    }

    @Test
    fun `selectApkAsset rejects incompatible ABIs and non-apk assets and supports universal fallback`() {
        val checksum = ReleaseAsset(
            name = "app-arm64-v8a-release.apk.sha256",
            downloadUrl = "https://github.com/sakiburrahman263967/house/releases/download/v2.0.159/sha256",
            sizeBytes = 64L,
        )
        val blankUrl = ReleaseAsset(
            name = "app-arm64-v8a-release.apk",
            downloadUrl = "   ",
            sizeBytes = 100L,
        )
        val fakeUniversal = ReleaseAsset(
            name = "app-universal-arm64-v8a.apk",
            downloadUrl = "https://github.com/sakiburrahman263967/house/releases/download/v2.0.159/app-universal-arm64-v8a.apk",
            sizeBytes = 20_000_000L,
        )

        assertNull(AppUpdateLogic.selectApkAsset(listOf(arm64Asset), arrayOf("armeabi-v7a")))
        assertNull(AppUpdateLogic.selectApkAsset(listOf(arm64Asset, arm32Asset), arrayOf("x86_64")))
        assertNull(AppUpdateLogic.selectApkAsset(listOf(arm64Asset), emptyArray()))
        assertNull(AppUpdateLogic.selectApkAsset(listOf(arm64Asset), arrayOf("   ")))
        assertNull(AppUpdateLogic.selectApkAsset(listOf(checksum, blankUrl), arrayOf("arm64-v8a")))
        assertNull(AppUpdateLogic.selectApkAsset(listOf(fakeUniversal), arrayOf("x86_64")))

        assertEquals(
            universalAsset,
            AppUpdateLogic.selectApkAsset(listOf(arm64Asset, universalAsset), arrayOf("x86_64")),
        )
    }

    @Test
    fun `shouldRunAutoCheck enforces toggle, 6-hour interval, and backwards clock`() {
        val interval = AppUpdateLogic.THROTTLE_INTERVAL_MS
        val base = 1_700_000_000_000L

        assertFalse(AppUpdateLogic.shouldRunAutoCheck(false, 0L, base))
        assertFalse(AppUpdateLogic.shouldRunAutoCheck(false, base, base + interval * 10))

        assertTrue(AppUpdateLogic.shouldRunAutoCheck(true, 0L, base))
        assertFalse(AppUpdateLogic.shouldRunAutoCheck(true, base, base))
        assertFalse(AppUpdateLogic.shouldRunAutoCheck(true, base, base + interval - 1L))
        assertTrue(AppUpdateLogic.shouldRunAutoCheck(true, base, base + interval))
        assertTrue(AppUpdateLogic.shouldRunAutoCheck(true, base, base + interval + 60_000L))
        assertTrue(AppUpdateLogic.shouldRunAutoCheck(true, base, base - 5_000L))
    }

    @Test
    fun `parseReleaseJson parses stable releases and ignores draft, prerelease, or invalid payloads`() {
        val payload = """
            {
              "tag_name": "v2.0.159",
              "draft": false,
              "prerelease": false,
              "body": "Fixes live TV playback.",
              "assets": [
                {
                  "name": "app-arm64-v8a-release.apk",
                  "browser_download_url": "https://github.com/sakiburrahman263967/house/releases/download/v2.0.159/app-arm64-v8a-release.apk",
                  "size": 28755507
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdateLogic.parseReleaseJson(payload)
        assertNotNull(parsed)
        assertEquals("v2.0.159", parsed!!.tagName)
        assertEquals(AppVersion(2, 0, 159), parsed.version)
        assertEquals("Fixes live TV playback.", parsed.releaseNotes)
        assertEquals(1, parsed.assets.size)
        assertEquals(28_755_507L, parsed.assets[0].sizeBytes)

        assertNull(AppUpdateLogic.parseReleaseJson("""{"tag_name":"v2.0.159","draft":true,"prerelease":false}"""))
        assertNull(AppUpdateLogic.parseReleaseJson("""{"tag_name":"v2.0.159","draft":false,"prerelease":true}"""))
        assertNull(AppUpdateLogic.parseReleaseJson("""{"tag_name":"nightly","draft":false,"prerelease":false}"""))
        assertNull(AppUpdateLogic.parseReleaseJson("not json"))
        assertNull(AppUpdateLogic.parseReleaseJson("[]"))

        val nullBody = AppUpdateLogic.parseReleaseJson("""{"tag_name":"v2.0.160","body":null,"assets":[]}""")
        assertNotNull(nullBody)
        assertEquals("", nullBody!!.releaseNotes)
    }

    @Test
    fun `verifyDownloadedFileSize and isAllowedDownloadUrl enforce integrity`() {
        assertTrue(AppUpdateLogic.verifyDownloadedFileSize(1024L, 1024L))
        assertFalse(AppUpdateLogic.verifyDownloadedFileSize(1023L, 1024L))
        assertTrue(AppUpdateLogic.verifyDownloadedFileSize(512L, 0L))
        assertFalse(AppUpdateLogic.verifyDownloadedFileSize(0L, 0L))
        assertFalse(AppUpdateLogic.verifyDownloadedFileSize(0L, 1024L))

        assertTrue(AppUpdateLogic.isAllowedDownloadUrl(arm64Asset.downloadUrl))
        assertTrue(AppUpdateLogic.isAllowedDownloadUrl("https://api.github.com/repos/a/b/releases/assets/1"))
        assertTrue(AppUpdateLogic.isAllowedDownloadUrl("https://objects.githubusercontent.com/file.apk"))
        assertTrue(AppUpdateLogic.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/file.apk"))

        assertFalse(AppUpdateLogic.isAllowedDownloadUrl("http://github.com/a/b/file.apk"))
        assertFalse(AppUpdateLogic.isAllowedDownloadUrl("https://evil-github.com/file.apk"))
        assertFalse(AppUpdateLogic.isAllowedDownloadUrl("https://github.com.evil.com/file.apk"))
        assertFalse(AppUpdateLogic.isAllowedDownloadUrl(""))
    }

    @Test
    fun `IptvClient splitUrlAndPipeHeaders decodes and merges pipe headers`() {
        val raw = "https://live.example.com/ch.m3u8|User-Agent=My%20Player%2F1.0&Referer=https%3A%2F%2Fsite.example.com%2F&origin=https://site.example.com&cookie=sid%3D123"
        val (clean, headers) = IptvClient.splitUrlAndPipeHeaders(
            rawUrl = raw,
            baseHeaders = mapOf("User-Agent" to "OldUA", "X-Custom" to "1"),
        )
        assertEquals("https://live.example.com/ch.m3u8", clean)
        assertEquals("My Player/1.0", headers["User-Agent"])
        assertEquals("https://site.example.com/", headers["Referer"])
        assertEquals("https://site.example.com", headers["Origin"])
        assertEquals("sid=123", headers["Cookie"])
        assertEquals("1", headers["X-Custom"])

        val (plainUrl, plainHeaders) = IptvClient.splitUrlAndPipeHeaders("https://live.example.com/plain.m3u8")
        assertEquals("https://live.example.com/plain.m3u8", plainUrl)
        assertTrue(plainHeaders.isEmpty())

        val (noEqUrl, _) = IptvClient.splitUrlAndPipeHeaders("https://live.example.com/stream|notheader")
        assertEquals("https://live.example.com/stream|notheader", noEqUrl)
    }
}
