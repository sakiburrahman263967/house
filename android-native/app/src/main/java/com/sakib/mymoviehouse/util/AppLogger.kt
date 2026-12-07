package com.sakib.mymoviehouse.util

import android.util.Log
import java.net.URI

/**
 * Centralized masked feature logger with tags ADDON, DL, TRAILER, STREAMS.
 * Masks tokens, credentials, API keys, sensitive headers, and long URLs (host only).
 */
object AppLogger {

    const val TAG_ADDON = "ADDON"
    const val TAG_DL = "DL"
    const val TAG_TRAILER = "TRAILER"
    const val TAG_STREAMS = "STREAMS"
    const val TAG_PROVIDERS = "PROVIDERS"
    const val TAG_CACHE = "CACHE"
    const val TAG_START = "START"
    const val TAG_PLAYER = "PLAYER"
    const val TAG_LIVETV = "LIVETV"

    @Volatile
    var enabled: Boolean = true

    private val URL_REGEX = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
    private val SENSITIVE_KV_REGEX = Regex(
        "(?i)\\b(api_?key|access_?token|auth_?token|token|password|passwd|pw|secret|session|cookie|x-emby-token)\\b\\s*[:=]\\s*([^\\s&,;\"']+)"
    )
    private val BEARER_REGEX = Regex("(?i)\\b(Bearer)\\s+[A-Za-z0-9._~+/=-]+")
    private val SENSITIVE_HEADER_KEYS = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "x-emby-token",
        "x-client-token",
        "x-tr-signature",
        "x-api-key",
        "api-key",
        "token",
    )

    fun addon(message: String) = d(TAG_ADDON, message)
    fun addonError(message: String, t: Throwable? = null) = e(TAG_ADDON, message, t)

    fun dl(message: String) = d(TAG_DL, message)
    fun dlWarn(message: String) = w(TAG_DL, message)
    fun dlError(message: String, t: Throwable? = null) = e(TAG_DL, message, t)

    fun trailer(message: String) = d(TAG_TRAILER, message)
    fun trailerError(message: String, t: Throwable? = null) = e(TAG_TRAILER, message, t)

    fun streams(message: String) = d(TAG_STREAMS, message)
    fun streamsWarn(message: String) = w(TAG_STREAMS, message)
    fun streamsError(message: String, t: Throwable? = null) = e(TAG_STREAMS, message, t)

    fun providers(message: String) = d(TAG_PROVIDERS, message)
    fun providersWarn(message: String) = w(TAG_PROVIDERS, message)
    fun providersError(message: String, t: Throwable? = null) = e(TAG_PROVIDERS, message, t)

    fun cache(message: String) = d(TAG_CACHE, message)
    fun cacheWarn(message: String) = w(TAG_CACHE, message)

    fun start(message: String) = d(TAG_START, message)

    fun player(message: String) = d(TAG_PLAYER, message)
    fun playerWarn(message: String) = w(TAG_PLAYER, message)
    fun playerError(message: String, t: Throwable? = null) = e(TAG_PLAYER, message, t)

    fun liveTv(message: String) = d(TAG_LIVETV, message)
    fun liveTvWarn(message: String) = w(TAG_LIVETV, message)
    fun liveTvError(message: String, t: Throwable? = null) = e(TAG_LIVETV, message, t)

    fun d(tag: String, message: String) {
        if (!enabled) return
        val safe = maskText(message)
        runCatching { Log.d(tag, safe) }
    }

    fun w(tag: String, message: String) {
        if (!enabled) return
        val safe = maskText(message)
        runCatching { Log.w(tag, safe) }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (!enabled) return
        val safeMsg = maskText(message)
        val errMsg = throwable?.localizedMessage?.let { " (${maskText(it)})" }.orEmpty()
        runCatching { Log.e(tag, "$safeMsg$errMsg", throwable) }
    }

    /**
     * Masks URL to host-only form (scheme://host[:port]), stripping userinfo, paths, queries, and tokens.
     */
    fun maskUrl(rawUrl: String?): String {
        val raw = rawUrl?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        if (raw.startsWith("magnet:", ignoreCase = true)) {
            val dn = Regex("[?&]dn=([^&]+)").find(raw)?.groupValues?.getOrNull(1)
            return if (!dn.isNullOrBlank()) "magnet:[masked:$dn]" else "magnet:[masked]"
        }
        return try {
            val uri = URI(raw)
            val host = uri.host
            val scheme = uri.scheme
            val port = uri.port
            if (!host.isNullOrBlank()) {
                val portSuffix = if (port > 0) ":$port" else ""
                if (!scheme.isNullOrBlank()) "$scheme://$host$portSuffix" else "$host$portSuffix"
            } else {
                fallbackHostOnly(raw)
            }
        } catch (_: Exception) {
            fallbackHostOnly(raw)
        }
    }

    private fun fallbackHostOnly(raw: String): String {
        val scheme = if (raw.contains("://")) raw.substringBefore("://") + "://" else ""
        val afterScheme = raw.substringAfter("://", raw)
        val noCreds = afterScheme.substringAfter("@", afterScheme)
        val hostPart = noCreds.substringBefore("/").substringBefore("?").substringBefore("#")
        return if (hostPart.isNotBlank()) "$scheme$hostPart" else "<masked-url>"
    }

    fun maskHeaders(headers: Map<String, String>): String {
        if (headers.isEmpty()) return "{}"
        return headers.entries.joinToString(", ", prefix = "{", postfix = "}") { (k, v) ->
            val lower = k.lowercase()
            val maskedVal = if (lower in SENSITIVE_HEADER_KEYS || lower.contains("token") || lower.contains("auth") || lower.contains("secret") || lower.contains("key")) {
                "***"
            } else {
                val cleanV = maskText(v)
                if (cleanV.length > 48) cleanV.take(45) + "..." else cleanV
            }
            "$k=$maskedVal"
        }
    }

    fun maskText(input: String?): String {
        val text = input ?: return ""
        var out = URL_REGEX.replace(text) { m -> maskUrl(m.value) }
        out = BEARER_REGEX.replace(out) { m -> "${m.groupValues[1]} ***" }
        out = SENSITIVE_KV_REGEX.replace(out) { m -> "${m.groupValues[1]}=***" }
        return out
    }
}
