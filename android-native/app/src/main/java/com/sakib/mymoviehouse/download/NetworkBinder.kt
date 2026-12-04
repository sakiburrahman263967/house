package com.sakib.mymoviehouse.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class BoundNetworkClient(
    val transportType: String, // "WIFI" or "CELLULAR"
    val client: OkHttpClient,
    val networkHandle: Long = 0L,
)

class BoundNetworkSession(
    val clients: List<BoundNetworkClient>,
    private val connectivityManager: ConnectivityManager?,
    private val callbacks: List<ConnectivityManager.NetworkCallback>,
) {
    fun release() {
        val cm = connectivityManager ?: return
        callbacks.forEach { cb ->
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        AppLogger.dl("NetworkBinder released ${callbacks.size} network callbacks")
    }
}

/**
 * Multi-network socket binder for segmented downloads:
 * - Binds separate OkHttpClient instances to Wi-Fi and Cellular sockets via Network.socketFactory
 * - Keeps private / LAN / RFC1918 / localhost / BDIX, user-marked Wi-Fi-only hosts, and
 *   cellular-failed fallback hosts strictly on Wi-Fi only (never cellular)
 * - Releases ConnectivityManager callbacks cleanly when downloads pause/complete
 */
object NetworkBinder {

    const val TRANSPORT_WIFI = "WIFI"
    const val TRANSPORT_CELLULAR = "CELLULAR"
    const val TRANSPORT_DEFAULT = "DEFAULT"

    private val autoFallbackWifiOnlyHosts = ConcurrentHashMap.newKeySet<String>()

    fun extractNormalizedHost(urlOrHost: String): String {
        val raw = urlOrHost.trim()
        if (raw.isBlank()) return ""
        val host = if (raw.contains("://")) {
            runCatching { URI(raw).host }.getOrNull().orEmpty()
        } else {
            val auth = raw.substringBefore('/').substringBefore('?').substringBefore('#')
            if (auth.startsWith("[")) auth.substringBefore("]") else auth.substringBefore(':')
        }
        return host.trim().trimStart('[').trimEnd(']').lowercase()
    }

    fun markHostCellularFailed(urlOrHost: String) {
        val host = extractNormalizedHost(urlOrHost)
        if (host.isNotBlank() && autoFallbackWifiOnlyHosts.add(host)) {
            AppLogger.dlWarn("Cellular failed for host=${AppLogger.maskUrl(urlOrHost)} -> automatic fallback to Wi-Fi only")
        }
    }

    fun isHostAutoFallbackWifiOnly(urlOrHost: String): Boolean {
        val host = extractNormalizedHost(urlOrHost)
        return host.isNotBlank() && autoFallbackWifiOnlyHosts.contains(host)
    }

    fun clearAutoFallbackHost(urlOrHost: String) {
        val host = extractNormalizedHost(urlOrHost)
        if (host.isNotBlank()) autoFallbackWifiOnlyHosts.remove(host)
    }

    fun clearAllAutoFallbackHosts() {
        autoFallbackWifiOnlyHosts.clear()
    }

    fun shouldForceWifiOnly(
        url: String,
        userMarkedWifiHosts: Set<String> = emptySet(),
        autoFallbackHosts: Set<String> = autoFallbackWifiOnlyHosts,
    ): Boolean {
        if (isPrivateOrLanHost(url)) return true
        val host = extractNormalizedHost(url)
        if (host.isBlank()) return false
        if (autoFallbackHosts.any { it.equals(host, ignoreCase = true) }) return true
        return userMarkedWifiHosts.any { extractNormalizedHost(it) == host }
    }

    fun isPrivateOrLanHost(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase()?.trim() }.getOrNull().orEmpty()
        if (host.isBlank()) return false
        val stripped = host.trimStart('[').trimEnd(']')
        if (stripped == "localhost" ||
            stripped.endsWith(".local") ||
            stripped.endsWith(".internal") ||
            stripped.endsWith(".lan") ||
            stripped.endsWith(".home") ||
            stripped.endsWith(".bdix") ||
            !stripped.contains('.')
        ) {
            return true
        }
        // IPv6 loopback / link-local / ULA
        if (stripped == "::1" ||
            stripped.startsWith("fe80:") ||
            stripped.startsWith("fc") ||
            stripped.startsWith("fd")
        ) {
            return true
        }
        // IPv4 private / loopback / link-local / CGNAT
        val octets = stripped.split('.')
        if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
            val a = octets[0].toInt()
            val b = octets[1].toInt()
            return when {
                a == 10 -> true // 10.0.0.0/8
                a == 127 -> true // 127.0.0.0/8 loopback
                a == 169 && b == 254 -> true // 169.254.0.0/16 link-local
                a == 172 && b in 16..31 -> true // 172.16.0.0/12
                a == 192 && b == 168 -> true // 192.168.0.0/16
                a == 100 && b in 64..127 -> true // 100.64.0.0/10 CGNAT / local ISP intranet
                else -> false
            }
        }
        return false
    }

    fun selectBoundClientForWorker(
        url: String,
        boundClients: List<BoundNetworkClient>,
        workerIndex: Int,
        userMarkedWifiHosts: Set<String> = emptySet(),
        autoFallbackHosts: Set<String> = autoFallbackWifiOnlyHosts,
    ): BoundNetworkClient? {
        if (boundClients.isEmpty()) return null
        val forceWifi = shouldForceWifiOnly(url, userMarkedWifiHosts, autoFallbackHosts)
        val pool = if (forceWifi) {
            boundClients.filter { it.transportType == TRANSPORT_WIFI }
        } else {
            boundClients
        }
        if (pool.isEmpty()) return null
        val idx = ((workerIndex % pool.size) + pool.size) % pool.size
        return pool[idx]
    }

    fun selectClientForWorker(
        url: String,
        boundClients: List<BoundNetworkClient>,
        workerIndex: Int,
        defaultClient: OkHttpClient,
    ): OkHttpClient = selectClientForWorker(
        url = url,
        boundClients = boundClients,
        workerIndex = workerIndex,
        defaultClient = defaultClient,
        userMarkedWifiHosts = emptySet(),
        autoFallbackHosts = autoFallbackWifiOnlyHosts,
    )

    fun selectClientForWorker(
        url: String,
        boundClients: List<BoundNetworkClient>,
        workerIndex: Int,
        defaultClient: OkHttpClient,
        userMarkedWifiHosts: Set<String>,
        autoFallbackHosts: Set<String> = autoFallbackWifiOnlyHosts,
    ): OkHttpClient {
        return selectBoundClientForWorker(
            url = url,
            boundClients = boundClients,
            workerIndex = workerIndex,
            userMarkedWifiHosts = userMarkedWifiHosts,
            autoFallbackHosts = autoFallbackHosts,
        )?.client ?: defaultClient
    }

    suspend fun acquireSession(
        context: Context,
        enableCellularBoost: Boolean,
        readTimeoutSec: Long = 30L,
    ): BoundNetworkSession {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return BoundNetworkSession(emptyList(), null, emptyList())

        val callbacks = mutableListOf<ConnectivityManager.NetworkCallback>()
        val clients = mutableListOf<BoundNetworkClient>()

        val wifiNetwork = requestTransportNetwork(cm, NetworkCapabilities.TRANSPORT_WIFI, callbacks, timeoutMs = 1_500L)
        if (wifiNetwork != null) {
            clients.add(
                BoundNetworkClient(
                    transportType = TRANSPORT_WIFI,
                    client = buildBoundClient(wifiNetwork, readTimeoutSec),
                    networkHandle = runCatching { wifiNetwork.networkHandle }.getOrDefault(0L),
                )
            )
        }

        if (enableCellularBoost) {
            val cellNetwork = requestTransportNetwork(cm, NetworkCapabilities.TRANSPORT_CELLULAR, callbacks, timeoutMs = 2_500L)
            if (cellNetwork != null) {
                clients.add(
                    BoundNetworkClient(
                        transportType = TRANSPORT_CELLULAR,
                        client = buildBoundClient(cellNetwork, readTimeoutSec),
                        networkHandle = runCatching { cellNetwork.networkHandle }.getOrDefault(0L),
                    )
                )
            }
        }

        AppLogger.dl(
            "NetworkBinder acquired transports=${clients.joinToString(",") { it.transportType }} (cellularBoost=$enableCellularBoost)"
        )
        return BoundNetworkSession(clients, cm, callbacks)
    }

    private suspend fun requestTransportNetwork(
        cm: ConnectivityManager,
        transport: Int,
        callbacksOut: MutableList<ConnectivityManager.NetworkCallback>,
        timeoutMs: Long,
    ): Network? {
        val deferred = CompletableDeferred<Network?>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!deferred.isCompleted) deferred.complete(network)
            }

            override fun onUnavailable() {
                if (!deferred.isCompleted) deferred.complete(null)
            }
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(transport)
            .build()

        val requested = runCatching {
            cm.requestNetwork(req, callback)
            callbacksOut.add(callback)
            true
        }.getOrElse { e ->
            AppLogger.dlWarn("NetworkBinder requestNetwork failed transport=$transport: ${e.localizedMessage}")
            false
        }
        if (!requested) return null

        val network = withTimeoutOrNull(timeoutMs) { deferred.await() }
        if (network == null) {
            runCatching { cm.unregisterNetworkCallback(callback) }
            callbacksOut.remove(callback)
        }
        return network
    }

    private fun buildBoundClient(network: Network, readTimeoutSec: Long): OkHttpClient {
        val boundDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val perNet = runCatching { network.getAllByName(hostname).toList() }.getOrNull()
                return if (!perNet.isNullOrEmpty()) perNet else Dns.SYSTEM.lookup(hostname)
            }
        }
        return OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .socketFactory(network.socketFactory)
            .dns(boundDns)
            .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec.coerceIn(5L, 120L), TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
