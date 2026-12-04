package com.sakib.mymoviehouse.data.remote

import java.net.URI
import java.util.Locale

/**
 * Single easy-to-edit blocklist of ad, popup, redirect, and tracker hosts
 * used by both Film1K iframe/source extraction and CleanEmbedWebView.
 */
object AdBlockHostList {

    val blockedHosts: Set<String> = setOf(
        // Google & major ad networks
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "googletagmanager.com",
        "google-analytics.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "adnxs.com",
        "adsrvr.org",
        "amazon-adsystem.com",
        "criteo.com",
        "criteo.net",
        "outbrain.com",
        "taboola.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "smartadserver.com",
        "sharethrough.com",
        "mgid.com",
        "revcontent.com",

        // Popup / redirect / adult embed ad networks
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "propush.me",
        "exoclick.com",
        "exosrv.com",
        "realsrv.com",
        "syndication.realsrv.com",
        "trafficjunky.com",
        "trafficjunky.net",
        "juicyads.com",
        "tsyndicate.com",
        "tsvideo.sacdnssedge.com",
        "adtng.com",
        "acscdn.com",
        "onclkds.com",
        "clickadu.com",
        "clksite.com",
        "hilltopads.net",
        "adsterra.com",
        "adsterratools.com",
        "highperformanceformat.com",
        "topcreativeformat.com",
        "profitableratecpm.com",
        "wayfarerorthodox.com",
        "monetag.com",
        "richads.com",
        "evadav.com",
        "galaksion.com",
        "admaven.com",
        "adspyglass.com",
        "a-ads.com",
        "adcash.com",
        "onclickalgo.com",
        "onclickperformance.com",
        "bet365.com",
        "1xbet.com",

        // Analytics / fingerprinting / beacons
        "mc.yandex.ru",
        "histats.com",
        "whos.amung.us",
        "statcounter.com",
        "scorecardresearch.com",
        "hotjar.com",
        "mixpanel.com",
        "segment.io",
        "clarity.ms",
        "facebook.net",
    )

    private val adPathHints = listOf(
        "/vast.",
        "/vast?",
        "/vmap",
        "pagead/",
        "/popunder",
        "/interstitial",
        "/prebid",
        "/ads?",
        "/adserv",
        "/banner/",
        "doubleclick",
    )

    fun extractHost(rawUrl: String?): String {
        val raw = rawUrl?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        return try {
            val normalized = if (raw.startsWith("//")) "https:$raw" else raw
            URI(normalized).host.orEmpty().lowercase(Locale.US).trimEnd('.')
        } catch (_: Exception) {
            raw.substringAfter("://", raw)
                .substringAfter("@", raw.substringAfter("://", raw))
                .substringBefore("/")
                .substringBefore("?")
                .substringBefore(":")
                .lowercase(Locale.US)
                .trimEnd('.')
        }
    }

    fun isAdOrTrackerHost(host: String): Boolean {
        val clean = host.lowercase(Locale.US).trim().trimEnd('.')
        if (clean.isEmpty()) return false
        return blockedHosts.any { blocked ->
            clean == blocked || clean.endsWith(".$blocked")
        }
    }

    fun isAdOrTrackerUrl(url: String?): Boolean {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val host = extractHost(raw)
        if (isAdOrTrackerHost(host)) return true
        val lower = raw.lowercase(Locale.US)
        if (!lower.contains(".m3u8") && !lower.contains(".mp4")) {
            return adPathHints.any { lower.contains(it) }
        }
        return false
    }

    fun isSameOrSubdomain(targetUrl: String, baseUrl: String): Boolean {
        val targetHost = extractHost(targetUrl)
        val baseHost = extractHost(baseUrl)
        if (targetHost.isBlank() || baseHost.isBlank()) return false
        val baseRoot = baseHost.removePrefix("www.")
        val targetRoot = targetHost.removePrefix("www.")
        return targetRoot == baseRoot ||
            targetRoot.endsWith(".$baseRoot") ||
            baseRoot.endsWith(".$targetRoot")
    }
}
