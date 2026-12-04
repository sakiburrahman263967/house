package com.sakib.mymoviehouse.download

import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkBinderTest {

    @Test
    fun `isPrivateOrLanHost detects RFC1918 loopback CGNAT BDIX and IPv6 local`() {
        val lanUrls = listOf(
            "http://localhost:8096/stream.mp4",
            "http://127.0.0.1:8080/video.mkv",
            "http://10.16.100.244/Movies/Inception.mp4",
            "http://172.16.0.10/media.mp4",
            "http://172.31.255.10/media.mp4",
            "http://192.168.1.50:8096/video.mp4",
            "http://100.64.12.9/bdix/movie.mp4",
            "http://nas.local/movies/test.mp4",
            "http://emby.internal/item.mp4",
            "http://media.bdix/film.mp4",
            "http://ftpserver/film.mp4",
            "http://[fe80::1]/stream.mp4",
            "http://[fd12:3456::1]/stream.mp4",
        )
        lanUrls.forEach { url ->
            assertTrue("Expected LAN/private host for $url", NetworkBinder.isPrivateOrLanHost(url))
        }
    }

    @Test
    fun `isPrivateOrLanHost returns false for public CDN hosts`() {
        val publicUrls = listOf(
            "https://cdn.example.com/movie.mp4",
            "https://172.32.0.1/movie.mp4",
            "https://8.8.8.8/file.mp4",
            "https://100.128.0.1/file.mp4",
            "https://torrentio.strem.fun/stream.mp4",
        )
        publicUrls.forEach { url ->
            assertFalse("Expected public host for $url", NetworkBinder.isPrivateOrLanHost(url))
        }
    }

    @Test
    fun `selectClientForWorker forces LAN hosts to WiFi only even when Cellular exists`() {
        val defaultClient = OkHttpClient()
        val wifiClient = OkHttpClient()
        val cellClient = OkHttpClient()
        val bound = listOf(
            BoundNetworkClient(NetworkBinder.TRANSPORT_WIFI, wifiClient, 1L),
            BoundNetworkClient(NetworkBinder.TRANSPORT_CELLULAR, cellClient, 2L),
        )

        for (workerIdx in 0..7) {
            val chosen = NetworkBinder.selectClientForWorker(
                url = "http://192.168.1.100:8096/videos/test.mp4",
                boundClients = bound,
                workerIndex = workerIdx,
                defaultClient = defaultClient,
            )
            assertSame("Worker $workerIdx must use WiFi client for LAN host", wifiClient, chosen)
        }
    }

    @Test
    fun `selectClientForWorker round-robins across WiFi and Cellular for public hosts`() {
        val defaultClient = OkHttpClient()
        val wifiClient = OkHttpClient()
        val cellClient = OkHttpClient()
        val bound = listOf(
            BoundNetworkClient(NetworkBinder.TRANSPORT_WIFI, wifiClient, 1L),
            BoundNetworkClient(NetworkBinder.TRANSPORT_CELLULAR, cellClient, 2L),
        )

        val chosen0 = NetworkBinder.selectClientForWorker(
            url = "https://cdn.example.com/public/movie.mp4",
            boundClients = bound,
            workerIndex = 0,
            defaultClient = defaultClient,
        )
        val chosen1 = NetworkBinder.selectClientForWorker(
            url = "https://cdn.example.com/public/movie.mp4",
            boundClients = bound,
            workerIndex = 1,
            defaultClient = defaultClient,
        )

        assertSame(wifiClient, chosen0)
        assertSame(cellClient, chosen1)
    }

    @Test
    fun `user-marked BDIX host forces WiFi only even for public IP address`() {
        NetworkBinder.clearAllAutoFallbackHosts()
        val defaultClient = OkHttpClient()
        val wifiClient = OkHttpClient()
        val cellClient = OkHttpClient()
        val bound = listOf(
            BoundNetworkClient(NetworkBinder.TRANSPORT_WIFI, wifiClient, 1L),
            BoundNetworkClient(NetworkBinder.TRANSPORT_CELLULAR, cellClient, 2L),
        )

        val markedHosts = setOf("103.112.50.10", "bdix.example.net")
        for (workerIdx in 0..5) {
            val chosen = NetworkBinder.selectClientForWorker(
                url = "http://103.112.50.10:8096/Movies/Film.mp4",
                boundClients = bound,
                workerIndex = workerIdx,
                defaultClient = defaultClient,
                userMarkedWifiHosts = markedHosts,
            )
            assertSame("Worker $workerIdx must use WiFi only for user-marked BDIX host", wifiClient, chosen)
        }
    }

    @Test
    fun `automatic fallback forces WiFi only after cellular failure for public host`() {
        NetworkBinder.clearAllAutoFallbackHosts()
        val defaultClient = OkHttpClient()
        val wifiClient = OkHttpClient()
        val cellClient = OkHttpClient()
        val bound = listOf(
            BoundNetworkClient(NetworkBinder.TRANSPORT_WIFI, wifiClient, 1L),
            BoundNetworkClient(NetworkBinder.TRANSPORT_CELLULAR, cellClient, 2L),
        )
        val url = "https://isp-cache.example.org:8443/stream.mp4?token=secret"

        // Before cellular failure: worker 1 picks Cellular
        val before = NetworkBinder.selectClientForWorker(url, bound, workerIndex = 1, defaultClient = defaultClient)
        assertSame(cellClient, before)

        // Mark cellular failure -> automatic fallback to Wi-Fi only
        NetworkBinder.markHostCellularFailed(url)
        assertTrue(NetworkBinder.isHostAutoFallbackWifiOnly(url))

        for (workerIdx in 0..5) {
            val after = NetworkBinder.selectClientForWorker(url, bound, workerIndex = workerIdx, defaultClient = defaultClient)
            assertSame("After cellular failure, worker $workerIdx must stick to WiFi client", wifiClient, after)
        }
        NetworkBinder.clearAllAutoFallbackHosts()
    }
}
