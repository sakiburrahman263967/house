package com.sakib.mymoviehouse.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CloudStreamAdvancedTest {

    private val client = CloudStreamClient()

    @Test
    fun normalizeRepoUrl_handlesCloudstreamSchemesAndCsRepoRedirect() {
        assertEquals(
            "https://example.com/builds/repo.json",
            client.normalizeRepoUrl("cloudstreamrepo://example.com/builds/repo.json"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/user/repo/builds/repo.json",
            client.normalizeRepoUrl("https://cs.repo/?https://raw.githubusercontent.com/user/repo/builds/repo.json"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/user/myrepo/builds/repo.json",
            client.normalizeRepoUrl("https://github.com/user/myrepo"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/user/myrepo/main/repo.json",
            client.normalizeRepoUrl("https://github.com/user/myrepo/blob/main/repo.json"),
        )
    }

    @Test
    fun toJsDelivrUrl_convertsRawGithubUrlsWithAndWithoutRefsHeads() {
        assertEquals(
            "https://cdn.jsdelivr.net/gh/recloudstream/TestRepo@builds/repo.json",
            client.toJsDelivrUrl("https://raw.githubusercontent.com/recloudstream/TestRepo/builds/repo.json"),
        )
        assertEquals(
            "https://cdn.jsdelivr.net/gh/recloudstream/TestRepo@master/TestProvider.cs3",
            client.toJsDelivrUrl("https://raw.githubusercontent.com/recloudstream/TestRepo/refs/heads/master/TestProvider.cs3"),
        )
        val nonGithub = "https://example.org/plugins/repo.json"
        assertEquals(nonGithub, client.toJsDelivrUrl(nonGithub))
    }

    @Test
    fun buildDownloadCandidates_ordersMirrorFirstWhenPreferred() {
        val raw = "https://raw.githubusercontent.com/foo/bar/builds/plugin.cs3"
        val cdn = "https://cdn.jsdelivr.net/gh/foo/bar@builds/plugin.cs3"

        assertEquals(listOf(cdn, raw), client.buildDownloadCandidates(raw, preferJsDelivr = true))
        assertEquals(listOf(raw, cdn), client.buildDownloadCandidates(raw, preferJsDelivr = false))
    }

    @Test
    fun votingApiTransformUrl_matchesSha256WithFunnySalt() {
        val url = "https://example.com/plugins/Test.cs3"
        val hash = CloudStreamVotingApi.transformUrl(url)
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
        // Deterministic across calls
        assertEquals(hash, CloudStreamVotingApi.transformUrl("  $url  "))
    }

    @Test
    fun votingApiParseCountifyCount_extractsCountSafely() {
        assertEquals(42, CloudStreamVotingApi.parseCountifyCount("""{"count":42}"""))
        assertNull(CloudStreamVotingApi.parseCountifyCount("""{"error":"missing"}"""))
        assertNull(CloudStreamVotingApi.parseCountifyCount("not-json"))
    }

    @Test
    fun pluginLoaderSha256Helpers_validatePrefixedAndRawHashes() {
        val hex = "a".repeat(64)
        assertEquals(hex, CloudstreamPluginLoader.normalizeSha256Hash("sha256-${hex.uppercase()}"))
        assertNull(CloudstreamPluginLoader.normalizeSha256Hash("sha256-short"))

        val tmp = File.createTempFile("cs3_hash_test", ".bin")
        try {
            tmp.writeBytes("hello-cloudstream".toByteArray(Charsets.UTF_8))
            val actual = CloudstreamPluginLoader.sha256HexWithPrefix(tmp)
            assertTrue(actual.startsWith("sha256-"))
            assertTrue(CloudstreamPluginLoader.doesFileHashMatch(actual, actual))
            assertTrue(CloudstreamPluginLoader.doesFileHashMatch(actual.removePrefix("sha256-"), actual))
            assertTrue(CloudstreamPluginLoader.doesFileHashMatch(null, actual))
            assertFalse(CloudstreamPluginLoader.doesFileHashMatch("sha256-${"0".repeat(64)}", actual))
        } finally {
            tmp.delete()
        }
    }
}
