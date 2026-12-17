package com.sakib.mymoviehouse.data.remote

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.sakib.mymoviehouse.data.model.CastMember
import com.sakib.mymoviehouse.data.local.cache.HttpCacheEngine
import com.sakib.mymoviehouse.util.MediaImageUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp clients for standalone on-device networking (zero external backend).
 * - Pooled HTTP/2 + HTTP/1.1 ConnectionPool (24 idle conns, 5m keep-alive)
 * - Explicit in-memory TTL DNS cache (5 min)
 * - Transparent gzip enabled
 * - Single automatic retry on HTTP 5xx or SocketTimeoutException / transient IOException for GET/HEAD
 * - In-flight GET request deduplication so concurrent identical calls share one network request
 */
object HttpClients {

    private val castMemberDeserializer = JsonDeserializer { json, _, _ ->
        when {
            json == null || json.isJsonNull -> CastMember()
            json.isJsonPrimitive -> CastMember(name = runCatching { json.asString.trim() }.getOrDefault(""))
            json.isJsonObject -> {
                val obj = json.asJsonObject
                fun pickStr(vararg keys: String): String? {
                    for (k in keys) {
                        val el = obj.get(k) ?: continue
                        if (el.isJsonPrimitive) {
                            val s = runCatching { el.asString.trim() }.getOrNull()
                            if (!s.isNullOrBlank() && !s.equals("null", ignoreCase = true)) return s
                        }
                    }
                    return null
                }
                val rawPhoto = pickStr("photo", "profilePath", "profile_path", "image", "avatar", "poster")
                val normalizedPhoto = MediaImageUrl.normalizeCastPhoto(rawPhoto)
                    ?: rawPhoto?.takeIf { it.startsWith("/") && it.indexOf('/', 1) > 0 }
                CastMember(
                    name = pickStr("name", "actor", "title").orEmpty(),
                    character = pickStr("character", "role", "characterName"),
                    photo = normalizedPhoto,
                )
            }
            else -> CastMember()
        }
    }

    val gson: Gson = GsonBuilder()
        .registerTypeAdapter(CastMember::class.java, castMemberDeserializer)
        .create()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val dedupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightGetRequests = ConcurrentHashMap<String, Deferred<HttpFetchResult>>()

    private val sharedPool = ConnectionPool(24, 5, TimeUnit.MINUTES)

    private class CachedDns(
        private val ttlMs: Long = 5L * 60L * 1000L,
    ) : Dns {
        private data class Entry(val addresses: List<InetAddress>, val expiresAt: Long)
        private val cache = ConcurrentHashMap<String, Entry>()

        override fun lookup(hostname: String): List<InetAddress> {
            val now = System.currentTimeMillis()
            cache[hostname]?.let { entry ->
                if (now <= entry.expiresAt && entry.addresses.isNotEmpty()) {
                    return entry.addresses
                }
            }
            val resolved = Dns.SYSTEM.lookup(hostname)
            if (resolved.isNotEmpty()) {
                if (cache.size > 256) cache.clear()
                cache[hostname] = Entry(resolved, now + ttlMs)
            }
            return resolved
        }
    }

    private class Retry5xxAndTimeoutInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val isIdempotent = request.method.equals("GET", ignoreCase = true) ||
                request.method.equals("HEAD", ignoreCase = true)
            var lastException: IOException? = null
            var attempt = 0
            val maxAttempts = if (isIdempotent) 2 else 1

            while (attempt < maxAttempts) {
                attempt++
                try {
                    val response = chain.proceed(request)
                    if (isIdempotent && response.code in 500..599 && attempt < maxAttempts) {
                        response.close()
                        continue
                    }
                    return response
                } catch (e: SocketTimeoutException) {
                    lastException = e
                    if (!isIdempotent || attempt >= maxAttempts) throw e
                } catch (e: IOException) {
                    lastException = e
                    if (!isIdempotent || attempt >= maxAttempts) throw e
                }
            }
            throw lastException ?: IOException("Request failed")
        }
    }

    private val sharedDns = CachedDns()
    private val retryInterceptor = Retry5xxAndTimeoutInterceptor()

    @Volatile
    private var customStandardClientOverride: OkHttpClient? = null

    val standardClient: OkHttpClient
        get() = customStandardClientOverride ?: defaultStandardClient

    private val defaultStandardClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .dns(sharedDns)
            .addInterceptor(retryInterceptor)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    val fastLanClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .dns(sharedDns)
            .addInterceptor(retryInterceptor)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val healthCheckClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .dns(sharedDns)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    internal fun setStandardClientForTest(client: OkHttpClient?) {
        customStandardClientOverride = client
        inFlightGetRequests.clear()
    }

    data class HttpFetchResult(
        val statusCode: Int,
        val finalUrl: String,
        val body: String?,
        val contentType: String?,
        val etag: String? = null,
        val cacheMaxAgeSec: Long? = null,
        val notModified: Boolean = false,
        val errorMessage: String? = null,
    ) {
        val isSuccess: Boolean get() = statusCode in 200..299 && body != null
    }

    private val SENSITIVE_AUTH_HEADERS = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "x-emby-token",
        "x-client-token",
        "x-api-key",
        "api-key",
        "token",
    )

    fun hasSensitiveAuthHeaders(headers: Map<String, String>): Boolean {
        return headers.keys.any { k ->
            val lower = k.lowercase()
            lower in SENSITIVE_AUTH_HEADERS ||
                lower.contains("token") ||
                lower.contains("auth")
        }
    }

    suspend fun getString(
        url: String,
        useFastLan: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): String? {
        val res = getStringWithMeta(url = url, useFastLan = useFastLan, headers = headers)
        return if (res.isSuccess) res.body else null
    }

    suspend fun getStringWithMeta(
        url: String,
        useFastLan: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        ifNoneMatch: String? = null,
    ): HttpFetchResult {
        val dedupKey = buildDedupKey(url, useFastLan, headers, ifNoneMatch)
        while (true) {
            inFlightGetRequests[dedupKey]?.let { existing ->
                if (existing.isActive) {
                    return existing.await()
                }
            }

            var self: Deferred<HttpFetchResult>? = null
            val deferred = dedupScope.async(start = CoroutineStart.LAZY) {
                try {
                    executeGet(url, useFastLan, headers, ifNoneMatch)
                } finally {
                    self?.let { inFlightGetRequests.remove(dedupKey, it) }
                }
            }
            self = deferred
            val prev = inFlightGetRequests.putIfAbsent(dedupKey, deferred)
            if (prev != null) {
                deferred.cancel()
                if (!prev.isCancelled) {
                    return prev.await()
                }
                inFlightGetRequests.remove(dedupKey, prev)
                continue
            }
            deferred.start()
            return deferred.await()
        }
    }

    private suspend fun executeGet(
        url: String,
        useFastLan: Boolean,
        headers: Map<String, String>,
        ifNoneMatch: String?,
    ): HttpFetchResult = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
            .header("Accept", "application/json,text/html,application/xhtml+xml,*/*")

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (!ifNoneMatch.isNullOrBlank()) {
            reqBuilder.header("If-None-Match", ifNoneMatch)
        }

        val client = if (useFastLan) fastLanClient else standardClient
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(reqBuilder.build())
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!cont.isActive) return
                    cont.resumeWith(
                        Result.success(
                            HttpFetchResult(
                                statusCode = 0,
                                finalUrl = url,
                                body = null,
                                contentType = null,
                                errorMessage = e.localizedMessage ?: "Network error",
                            )
                        )
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { resp ->
                            val finalUrl = resp.request.url.toString()
                            val cType = resp.header("Content-Type")
                            val etag = resp.header("ETag")
                            val maxAge = parseCacheControlMaxAge(resp.header("Cache-Control"))
                            if (resp.code == 304) {
                                HttpFetchResult(
                                    statusCode = 304,
                                    finalUrl = finalUrl,
                                    body = null,
                                    contentType = cType,
                                    etag = etag ?: ifNoneMatch,
                                    cacheMaxAgeSec = maxAge,
                                    notModified = true,
                                )
                            } else {
                                val body = resp.body?.string()
                                HttpFetchResult(
                                    statusCode = resp.code,
                                    finalUrl = finalUrl,
                                    body = body,
                                    contentType = cType,
                                    etag = etag,
                                    cacheMaxAgeSec = maxAge,
                                    errorMessage = if (resp.code in 200..299) null else "HTTP ${resp.code}",
                                )
                            }
                        }
                    } catch (e: Exception) {
                        HttpFetchResult(
                            statusCode = 0,
                            finalUrl = url,
                            body = null,
                            contentType = null,
                            errorMessage = e.localizedMessage ?: "Network error",
                        )
                    }
                    if (cont.isActive) {
                        cont.resumeWith(Result.success(result))
                    }
                }
            })
        }
    }

    suspend fun timedGetString(
        url: String,
        useFastLan: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): Triple<Boolean, Long, String?> {
        val start = System.currentTimeMillis()
        return try {
            val res = getStringWithMeta(url = url, useFastLan = useFastLan, headers = headers)
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0L)
            if (res.isSuccess) {
                Triple(true, elapsed, res.body)
            } else {
                Triple(false, elapsed, res.errorMessage ?: "HTTP ${res.statusCode}")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0L)
            Triple(false, elapsed, e.localizedMessage ?: "Timeout")
        }
    }

    /**
     * Quick stream URL health probe (HEAD or 1-byte Range GET) before auto-starting playback
     * or download from a stale cached stream URL.
     */
    suspend fun probeStreamLatency(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): com.sakib.mymoviehouse.playback.StreamProbeResult = withContext(Dispatchers.IO) {
        val host = com.sakib.mymoviehouse.playback.FastStartPicker.extractHost(url)
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return@withContext com.sakib.mymoviehouse.playback.StreamProbeResult(
                url = url,
                host = host,
                alive = false,
                ttfbMs = 3_000L,
                error = "non-http",
            )
        }
        val cached = com.sakib.mymoviehouse.playback.HostProbeCache.getIfFresh(host)
        if (cached != null && !cached.alive) {
            return@withContext com.sakib.mymoviehouse.playback.StreamProbeResult(
                url = url,
                host = host,
                alive = false,
                ttfbMs = cached.ttfbMs,
                error = "cached dead host",
            )
        }
        val t0 = System.currentTimeMillis()
        try {
            val headReq = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            healthCheckClient.newCall(headReq).execute().use { resp ->
                val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                val cType = resp.header("Content-Type")
                val cLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val isHtml = cType?.contains("text/html", ignoreCase = true) == true
                if ((resp.isSuccessful || resp.code == 206) && !isHtml) {
                    com.sakib.mymoviehouse.playback.HostProbeCache.put(host, alive = true, ttfbMs = elapsed)
                    return@withContext com.sakib.mymoviehouse.playback.StreamProbeResult(
                        url = url,
                        host = host,
                        alive = true,
                        ttfbMs = elapsed,
                        statusCode = resp.code,
                        contentType = cType,
                        contentLength = cLen,
                    )
                }
                if (resp.code != 405 && resp.code != 403 && resp.code != 400) {
                    com.sakib.mymoviehouse.playback.HostProbeCache.put(host, alive = false, ttfbMs = elapsed)
                    return@withContext com.sakib.mymoviehouse.playback.StreamProbeResult(
                        url = url,
                        host = host,
                        alive = false,
                        ttfbMs = elapsed,
                        statusCode = resp.code,
                        contentType = cType,
                        error = if (isHtml) "text/html" else "HTTP ${resp.code}",
                    )
                }
            }
            val tRange = System.currentTimeMillis()
            val rangeReq = Request.Builder()
                .url(url)
                .get()
                .header("Range", "bytes=0-0")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            healthCheckClient.newCall(rangeReq).execute().use { resp ->
                val elapsed = (System.currentTimeMillis() - tRange).coerceAtLeast(1L)
                val cType = resp.header("Content-Type")
                val cLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val isHtml = cType?.contains("text/html", ignoreCase = true) == true
                val ok = (resp.isSuccessful || resp.code == 206) && !isHtml
                com.sakib.mymoviehouse.playback.HostProbeCache.put(host, alive = ok, ttfbMs = elapsed)
                com.sakib.mymoviehouse.playback.StreamProbeResult(
                    url = url,
                    host = host,
                    alive = ok,
                    ttfbMs = elapsed,
                    statusCode = resp.code,
                    contentType = cType,
                    contentLength = cLen,
                    error = if (ok) null else if (isHtml) "text/html" else "HTTP ${resp.code}",
                )
            }
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            com.sakib.mymoviehouse.playback.HostProbeCache.put(host, alive = false, ttfbMs = elapsed)
            com.sakib.mymoviehouse.playback.StreamProbeResult(
                url = url,
                host = host,
                alive = false,
                ttfbMs = elapsed,
                error = e.localizedMessage ?: "probe error",
            )
        }
    }

    suspend fun checkStreamUrlHealthy(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): Boolean = probeStreamLatency(url, headers).alive

    suspend inline fun <reified T> getJson(
        url: String,
        useFastLan: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): T? {
        val body = getString(url, useFastLan = useFastLan, headers = headers) ?: return null
        return withContext(Dispatchers.Default) {
            runCatching { gson.fromJson(body, T::class.java) }.getOrNull()
        }
    }

    suspend fun postJson(
        url: String,
        jsonBody: String,
        useFastLan: Boolean = true,
        headers: Map<String, String> = emptyMap(),
    ): String? = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody(jsonMediaType))
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
            .header("Content-Type", "application/json")

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val client = if (useFastLan) fastLanClient else standardClient
        client.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            response.body?.string()
        }
    }

    suspend fun postForm(
        url: String,
        fields: Map<String, String>,
        useFastLan: Boolean = true,
        headers: Map<String, String> = emptyMap(),
    ): String? = withContext(Dispatchers.IO) {
        val formBody = FormBody.Builder().apply {
            fields.forEach { (k, v) -> add(k, v) }
        }.build()

        val reqBuilder = Request.Builder()
            .url(url)
            .post(formBody)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val client = if (useFastLan) fastLanClient else standardClient
        client.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            response.body?.string()
        }
    }

    suspend fun downloadBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray? = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "CloudStream/3.0.0")
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        standardClient.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            response.body?.bytes()
        }
    }

    suspend fun getRedirectLocation(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String? = withContext(Dispatchers.IO) {
        val noRedirectClient = standardClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "CloudStream/3.0.0")
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        runCatching {
            noRedirectClient.newCall(reqBuilder.build()).execute().use { response ->
                response.header("Location")
            }
        }.getOrNull()
    }

    suspend fun postEmpty(
        url: String,
        useFastLan: Boolean = true,
        headers: Map<String, String> = emptyMap(),
    ): String? = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(url)
            .post("".toRequestBody(null))
            .header("User-Agent", "CloudStream/3.0.0")
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val client = if (useFastLan) fastLanClient else standardClient
        runCatching {
            client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()
            }
        }.getOrNull()
    }

    private fun parseCacheControlMaxAge(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val match = Regex("max-age=(\\d+)", RegexOption.IGNORE_CASE).find(header) ?: return null
        return match.groupValues.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun buildDedupKey(
        url: String,
        useFastLan: Boolean,
        headers: Map<String, String>,
        ifNoneMatch: String?,
    ): String {
        val hdrPart = headers.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
        return HttpCacheEngine.sha256Key("$useFastLan|$url|$hdrPart|${ifNoneMatch.orEmpty()}")
    }
}
