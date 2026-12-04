package com.sakib.mymoviehouse.data.local

import com.google.gson.Gson
import com.sakib.mymoviehouse.data.remote.CloudstreamPluginLoader
import com.sakib.mymoviehouse.data.remote.EmbyAndBdixClient
import com.sakib.mymoviehouse.data.remote.HttpClients
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Lightweight in-app NanoHTTPD server running locally on 127.0.0.1:8080 inside the phone.
 * Hosts the local CloudStream (.cs3 + BDIX) engine and header-forwarding HTTP proxy
 * without any external Render/Node.js backend.
 */
object LocalCloudstreamProxy {

    const val DEFAULT_PORT = 8080

    @Volatile
    private var server: LocalProxyServer? = null

    var activePort: Int = DEFAULT_PORT
        private set

    val baseUrl: String
        get() = "http://127.0.0.1:$activePort"

    val isRunning: Boolean
        get() = server?.isAlive == true

    @Synchronized
    fun ensureStarted(): Int {
        server?.let { if (it.isAlive) return activePort }

        for (candidatePort in listOf(DEFAULT_PORT, 18080, 28080)) {
            try {
                val instance = LocalProxyServer(candidatePort)
                instance.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
                server = instance
                activePort = instance.listeningPort
                return activePort
            } catch (_: Exception) {
                // Try fallback port if 8080 is already taken by another app
            }
        }
        return -1
    }

    fun buildLocalStreamProxyUrl(
        targetUrl: String,
        referer: String? = null,
        userAgent: String? = null,
        embyToken: String? = null,
    ): String {
        if (!isRunning) ensureStarted()
        if (!isRunning) return targetUrl
        val enc = { s: String -> URLEncoder.encode(s, StandardCharsets.UTF_8.name()) }
        return buildString {
            append(baseUrl).append("/proxy?url=").append(enc(targetUrl))
            if (!referer.isNullOrBlank()) append("&referer=").append(enc(referer))
            if (!userAgent.isNullOrBlank()) append("&ua=").append(enc(userAgent))
            if (!embyToken.isNullOrBlank()) append("&embyToken=").append(enc(embyToken))
        }
    }

    private class LocalProxyServer(port: Int) : NanoHTTPD("127.0.0.1", port) {

        private val gson = Gson()
        private val embyAndBdixClient = EmbyAndBdixClient()
        private val streamingClient: okhttp3.OkHttpClient by lazy {
            okhttp3.OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        override fun serve(session: IHTTPSession): Response {
            val uri = session.uri ?: "/"
            val params = session.parms.orEmpty()

            return when (uri) {
                "/health" -> jsonResponse(
                    Response.Status.OK,
                    mapOf(
                        "status" to "ok",
                        "mode" to "on-device-local-proxy",
                        "host" to "127.0.0.1:$listeningPort",
                        "loadedCs3Plugins" to CloudstreamPluginLoader.getLoadedPluginKeys().size,
                        "stremioAddons" to LocalSourcesStore.getAddons().count { it.enabled },
                    )
                )

                "/api/cloudstream/repos" -> jsonResponse(
                    Response.Status.OK,
                    mapOf(
                        "masterEnabled" to LocalSourcesStore.isCloudStreamMasterEnabled(),
                        "repos" to LocalSourcesStore.getCloudStreamRepos(),
                        "loadedCs3" to CloudstreamPluginLoader.getLoadedInfos(),
                    )
                )

                "/api/cloudstream/streams" -> {
                    val title = params["title"].orEmpty().trim()
                    if (title.isBlank()) {
                        return jsonResponse(Response.Status.OK, mapOf("streams" to emptyList<Any>()))
                    }
                    val type = params["type"] ?: "movie"
                    val isSeries = type == "series" || type == "tv"
                    val season = params["season"]?.toIntOrNull() ?: 1
                    val episode = params["episode"]?.toIntOrNull() ?: 1
                    val year = params["year"]
                    val imdbId = params["imdbId"]

                    val combined = runBlocking {
                        val cs3Streams = CloudstreamPluginLoader.queryLoadedPlugins(
                            title = title,
                            isSeries = isSeries,
                            season = season,
                            episode = episode,
                        )
                        val bdixStreams = if (LocalSourcesStore.isCloudStreamMasterEnabled()) {
                            runCatching {
                                embyAndBdixClient.searchEmbyAndBdix(
                                    embyServers = LocalSourcesStore.getEmbyServers(),
                                    title = title,
                                    imdbId = imdbId,
                                    year = year,
                                    isSeries = isSeries,
                                    season = season,
                                    episode = episode,
                                )
                            }.getOrDefault(emptyList())
                        } else emptyList()
                        (cs3Streams + bdixStreams).distinctBy { it.url ?: it.rawUrl }
                    }
                    jsonResponse(Response.Status.OK, mapOf("streams" to combined))
                }

                "/proxy" -> proxyStreamRequest(session, params)

                else -> jsonResponse(
                    Response.Status.NOT_FOUND,
                    mapOf("error" to "Unknown local proxy route: $uri")
                )
            }
        }

        private fun proxyStreamRequest(
            session: IHTTPSession,
            params: Map<String, String>,
        ): Response {
            val targetUrl = params["url"]?.takeIf { it.startsWith("http", true) }
                ?: return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Missing url")

            return try {
                val reqBuilder = Request.Builder().url(targetUrl)
                session.headers["range"]?.let { reqBuilder.header("Range", it) }
                params["referer"]?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("Referer", it) }
                params["embyToken"]?.takeIf { it.isNotBlank() }?.let { tok ->
                    reqBuilder.header("X-Emby-Token", tok)
                    reqBuilder.header("X-Emby-Authorization", "MediaBrowser Token=\"$tok\"")
                }
                reqBuilder.header(
                    "User-Agent",
                    params["ua"]?.takeIf { it.isNotBlank() }
                        ?: "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0",
                )

                val upstream = streamingClient.newCall(reqBuilder.build()).execute()
                val status = statusForCode(upstream.code)
                val body = upstream.body
                val contentType = body?.contentType()?.toString() ?: "application/octet-stream"
                val contentLen = body?.contentLength() ?: -1L
                val stream = body?.byteStream()
                if (stream == null) {
                    upstream.close()
                    return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Empty stream")
                }

                val res = if (contentLen >= 0) {
                    newFixedLengthResponse(status, contentType, stream, contentLen)
                } else {
                    newChunkedResponse(status, contentType, stream)
                }
                upstream.header("Accept-Ranges")?.let { res.addHeader("Accept-Ranges", it) }
                upstream.header("Content-Range")?.let { res.addHeader("Content-Range", it) }
                res
            } catch (e: Exception) {
                newFixedLengthResponse(
                    statusForCode(502),
                    MIME_PLAINTEXT,
                    e.localizedMessage ?: "Local proxy error"
                )
            }
        }

        private fun statusForCode(code: Int): Response.IStatus {
            Response.Status.values().firstOrNull { it.requestStatus == code }?.let { return it }
            return object : Response.IStatus {
                override fun getRequestStatus(): Int = code
                override fun getDescription(): String = "$code HTTP"
            }
        }

        private fun jsonResponse(status: Response.Status, payload: Any): Response {
            return newFixedLengthResponse(status, "application/json", gson.toJson(payload))
        }
    }
}
