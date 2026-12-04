package com.sakib.mymoviehouse.data.remote

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp clients for standalone on-device networking (zero external backend).
 * - standardClient: TMDB, Stremio addons, CloudStream GitHub repos, IPTV playlists
 * - fastLanClient: Short timeouts for BDIX / Emby / local FTP directory servers
 */
object HttpClients {

    val gson = Gson()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    val standardClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val fastLanClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    data class HttpFetchResult(
        val statusCode: Int,
        val finalUrl: String,
        val body: String?,
        val contentType: String?,
    ) {
        val isSuccess: Boolean get() = statusCode in 200..299 && body != null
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
    ): HttpFetchResult = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
            .header("Accept", "application/json,text/html,application/xhtml+xml,*/*")

        headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val client = if (useFastLan) fastLanClient else standardClient
        client.newCall(reqBuilder.build()).execute().use { response ->
            val finalUrl = response.request.url.toString()
            val cType = response.header("Content-Type")
            val body = response.body?.string()
            HttpFetchResult(
                statusCode = response.code,
                finalUrl = finalUrl,
                body = body,
                contentType = cType,
            )
        }
    }

    suspend fun timedGetString(
        url: String,
        useFastLan: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): Triple<Boolean, Long, String?> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MyMovieHouse/2.0")
                .header("Accept", "application/json,text/html,*/*")
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            val client = if (useFastLan) fastLanClient else standardClient
            client.newCall(reqBuilder.build()).execute().use { response ->
                val elapsed = System.currentTimeMillis() - start
                if (!response.isSuccessful) {
                    Triple(false, elapsed, "HTTP ${response.code}")
                } else {
                    Triple(true, elapsed, response.body?.string())
                }
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - start
            Triple(false, elapsed, e.localizedMessage ?: "Timeout")
        }
    }

    suspend inline fun <reified T> getJson(
        url: String,
        useFastLan: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): T? {
        val body = getString(url, useFastLan = useFastLan, headers = headers) ?: return null
        return withContext(Dispatchers.Default) {
            gson.fromJson(body, T::class.java)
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
}
