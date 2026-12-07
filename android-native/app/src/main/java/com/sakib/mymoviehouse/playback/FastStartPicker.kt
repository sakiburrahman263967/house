package com.sakib.mymoviehouse.playback

import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.data.remote.StreamUrlResolver
import com.sakib.mymoviehouse.download.DownloadEngine
import com.sakib.mymoviehouse.download.SizeRangeReducer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class PlaybackMode(val prefValue: String, val displayLabel: String) {
    FAST_START("fast_start", "Fast start"),
    HIGHEST_QUALITY("highest_quality", "Highest quality"),
    DATA_SAVER("data_saver", "Data saver");

    companion object {
        fun fromPref(raw: String?): PlaybackMode {
            return when (raw?.trim()?.lowercase(Locale.US)) {
                "highest_quality", "quality", "best" -> HIGHEST_QUALITY
                "data_saver", "saver", "small" -> DATA_SAVER
                else -> FAST_START
            }
        }
    }
}

enum class StreamTransportTier(val rank: Int, val label: String) {
    DIRECT(0, "direct"),
    HLS(1, "hls"),
    EMBED(2, "embed"),
    UNPLAYABLE(3, "unplayable");
}

data class StreamProbeResult(
    val url: String,
    val host: String,
    val alive: Boolean,
    val ttfbMs: Long,
    val statusCode: Int = 0,
    val contentType: String? = null,
    val contentLength: Long = -1L,
    val error: String? = null,
)

data class HostProbeEntry(
    val host: String,
    val alive: Boolean,
    val ttfbMs: Long,
    val checkedAtMs: Long,
)

data class RankedStreamCandidate(
    val stream: ResolvedStream,
    val mode: PlaybackMode,
    val tier: StreamTransportTier,
    val host: String,
    val effectiveLatencyMs: Long,
    val estimatedBytes: Long,
    val resolutionRank: Int,
    val score: Double,
    val reason: String,
)

object HostProbeCache {
    const val TTL_MS: Long = 10L * 60L * 1000L
    private val cache = ConcurrentHashMap<String, HostProbeEntry>()

    fun getIfFresh(host: String, nowMs: Long = System.currentTimeMillis()): HostProbeEntry? {
        val key = host.trim().lowercase(Locale.US)
        if (key.isEmpty()) return null
        val entry = cache[key] ?: return null
        if (nowMs - entry.checkedAtMs > TTL_MS) {
            cache.remove(key)
            return null
        }
        return entry
    }

    fun put(
        host: String,
        alive: Boolean,
        ttfbMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val key = host.trim().lowercase(Locale.US)
        if (key.isEmpty()) return
        cache[key] = HostProbeEntry(
            host = key,
            alive = alive,
            ttfbMs = ttfbMs.coerceAtLeast(1L),
            checkedAtMs = nowMs,
        )
    }

    fun clear() {
        cache.clear()
    }
}

object HostLatencyTracker {
    private const val MAX_SAMPLES = 9
    private val samplesByHost = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val persistedMedians = ConcurrentHashMap<String, Long>()

    @Volatile
    private var onMedianUpdated: ((Map<String, Long>) -> Unit)? = null

    fun setPersistenceHook(hook: ((Map<String, Long>) -> Unit)?) {
        onMedianUpdated = hook
    }

    fun loadPersistedMedians(initial: Map<String, Long>) {
        persistedMedians.clear()
        initial.forEach { (k, v) ->
            val key = k.trim().lowercase(Locale.US)
            if (key.isNotEmpty() && v > 0L) {
                persistedMedians[key] = v
            }
        }
    }

    fun recordTtff(host: String, ttffMs: Long) {
        val key = host.trim().lowercase(Locale.US)
        if (key.isEmpty() || ttffMs <= 0L || ttffMs > 60_000L) return
        val deque = samplesByHost.getOrPut(key) { ArrayDeque() }
        val median = synchronized(deque) {
            if (deque.size >= MAX_SAMPLES) deque.removeFirst()
            deque.addLast(ttffMs)
            val sorted = deque.sorted()
            sorted[sorted.size / 2]
        }
        persistedMedians[key] = median
        onMedianUpdated?.invoke(exportMedians())
    }

    fun medianTtffMs(host: String): Long? {
        val key = host.trim().lowercase(Locale.US)
        if (key.isEmpty()) return null
        val deque = samplesByHost[key]
        if (deque != null) {
            val median = synchronized(deque) {
                if (deque.isEmpty()) null else deque.sorted()[deque.size / 2]
            }
            if (median != null) return median
        }
        return persistedMedians[key]
    }

    fun exportMedians(): Map<String, Long> = HashMap(persistedMedians)

    fun clear() {
        samplesByHost.clear()
        persistedMedians.clear()
    }
}

object FastStartPicker {

    private const val MIN_HEALTHY_MOVIE_BYTES = 80L * 1024L * 1024L
    private const val MIN_HEALTHY_EPISODE_BYTES = 25L * 1024L * 1024L
    private const val BLOAT_MOVIE_BYTES = 6L * 1024L * 1024L * 1024L
    private const val BLOAT_EPISODE_BYTES = 2_500L * 1024L * 1024L

    fun extractHost(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            URI(trimmed).host?.lowercase(Locale.US).orEmpty()
        }.getOrDefault("").ifBlank {
            trimmed.substringAfter("://", trimmed)
                .substringAfter("@", trimmed.substringAfter("://", trimmed))
                .substringBefore("/")
                .substringBefore("?")
                .substringBefore(":")
                .lowercase(Locale.US)
        }
    }

    fun classifyTier(stream: ResolvedStream): StreamTransportTier {
        if (!stream.isPlayable || stream.playableUrl.isBlank()) return StreamTransportTier.UNPLAYABLE
        if (stream.isEmbed) return StreamTransportTier.EMBED
        if (stream.isHls || stream.playableUrl.contains(".m3u8", ignoreCase = true)) {
            return StreamTransportTier.HLS
        }
        return StreamTransportTier.DIRECT
    }

    fun resolutionRank(stream: ResolvedStream, estBytes: Long, isSeries: Boolean): Int {
        val truth = SizeRangeReducer.inspectQualityTruth(stream, estBytes, isSeries)
        val q = truth.realQuality.uppercase(Locale.US)
        val raw = when {
            q.contains("4K") || q.contains("2160") -> 2160
            q.contains("1440") || q.contains("2K") -> 1440
            q.contains("1080") || q.contains("FHD") -> 1080
            q.contains("720") || q.contains("HD") -> 720
            q.contains("480") || q.contains("SD") -> 480
            else -> 540
        }
        return if (truth.isSuspicious4KLabel) raw.coerceAtMost(1080) else raw
    }

    fun selectProbeCandidates(
        streams: List<ResolvedStream>,
        maxCandidates: Int = 6,
        failedUrls: Set<String> = emptySet(),
    ): List<ResolvedStream> {
        return streams
            .asSequence()
            .filter {
                it.isPlayable &&
                    !it.isEmbed &&
                    it.playableUrl.startsWith("http", ignoreCase = true) &&
                    !failedUrls.contains(it.playableUrl)
            }
            .distinctBy { it.playableUrl }
            .sortedWith(
                compareBy<ResolvedStream> { classifyTier(it).rank }
                    .thenBy { DownloadEngine.isDirtyStream(it) }
                    .thenByDescending { it.isCustomFtp || it.isEmby }
                    .thenBy { HostLatencyTracker.medianTtffMs(extractHost(it.playableUrl)) ?: Long.MAX_VALUE }
                    .thenBy {
                        val b = DownloadEngine.extractStreamSizeBytes(it)
                        if (b > 0L) b else Long.MAX_VALUE
                    },
            )
            .take(maxCandidates.coerceIn(1, 10))
            .toList()
    }

    suspend fun probeTopCandidates(
        streams: List<ResolvedStream>,
        maxCandidates: Int = 6,
        timeoutMs: Long = 3_000L,
        failedUrls: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        probeFn: suspend (ResolvedStream) -> StreamProbeResult,
    ): Map<String, StreamProbeResult> = coroutineScope {
        val candidates = selectProbeCandidates(streams, maxCandidates, failedUrls)
        if (candidates.isEmpty()) return@coroutineScope emptyMap()

        val cached = linkedMapOf<String, StreamProbeResult>()
        val needLive = mutableListOf<ResolvedStream>()
        for (st in candidates) {
            val host = extractHost(st.playableUrl)
            val fresh = HostProbeCache.getIfFresh(host, nowMs)
            if (fresh != null) {
                cached[st.playableUrl] = StreamProbeResult(
                    url = st.playableUrl,
                    host = host,
                    alive = fresh.alive,
                    ttfbMs = fresh.ttfbMs,
                )
            } else {
                needLive.add(st)
            }
        }

        val liveResults = needLive.map { st ->
            async {
                val host = extractHost(st.playableUrl)
                val res = withTimeoutOrNull(timeoutMs + 250L) {
                    runCatching { probeFn(st) }.getOrNull()
                } ?: StreamProbeResult(
                    url = st.playableUrl,
                    host = host,
                    alive = false,
                    ttfbMs = timeoutMs,
                    error = "probe timeout",
                )
                HostProbeCache.put(host = res.host.ifBlank { host }, alive = res.alive, ttfbMs = res.ttfbMs)
                st.playableUrl to res
            }
        }.awaitAll()

        val merged = LinkedHashMap<String, StreamProbeResult>(cached)
        liveResults.forEach { (url, res) -> merged[url] = res }
        merged
    }

    fun rankCandidates(
        streams: List<ResolvedStream>,
        mode: PlaybackMode = PlaybackMode.FAST_START,
        preferredQuality: String = "auto",
        preferredLanguage: String = "auto",
        isSeries: Boolean = false,
        probeResults: Map<String, StreamProbeResult> = emptyMap(),
        failedUrls: Set<String> = emptySet(),
        hostMedians: Map<String, Long> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
    ): List<RankedStreamCandidate> {
        val eligible = streams
            .filter { it.isPlayable && it.playableUrl.isNotBlank() && !failedUrls.contains(it.playableUrl) }
            .distinctBy { it.playableUrl }
        if (eligible.isEmpty()) return emptyList()

        val hasNonEmbed = eligible.any { classifyTier(it) != StreamTransportTier.EMBED }
        val filtered = if (hasNonEmbed) {
            eligible.filter { classifyTier(it) != StreamTransportTier.EMBED }
        } else {
            eligible
        }

        val hasDirect = filtered.any { classifyTier(it) == StreamTransportTier.DIRECT }
        val canonPrefQ = preferredQuality.trim()
            .takeIf { it.isNotBlank() && !it.equals("auto", ignoreCase = true) }
            ?.let { SizeRangeReducer.canonicalQualityKey(it) }
            ?.uppercase(Locale.US)
        val canonLang = preferredLanguage.trim()
            .takeIf { it.isNotBlank() && !it.equals("auto", ignoreCase = true) }
            ?.uppercase(Locale.US)

        return filtered.map { st ->
            val host = extractHost(st.playableUrl)
            val tier = classifyTier(st)
            val probe = probeResults[st.playableUrl]
            val cached = HostProbeCache.getIfFresh(host, nowMs)
            val learnedMs = hostMedians[host] ?: HostLatencyTracker.medianTtffMs(host)

            val isDead = when {
                probe != null -> !probe.alive
                cached != null -> !cached.alive
                else -> false
            }

            val baselineLatencyMs = when {
                st.isCustomFtp || st.isEmby -> 140L
                tier == StreamTransportTier.DIRECT -> 600L
                tier == StreamTransportTier.HLS -> 1100L
                else -> 2400L
            }

            val effectiveLatencyMs = when {
                isDead -> 30_000L
                probe != null && probe.alive -> probe.ttfbMs.coerceAtLeast(1L)
                learnedMs != null -> learnedMs.coerceAtLeast(1L)
                cached != null && cached.alive -> cached.ttfbMs.coerceAtLeast(1L)
                else -> baselineLatencyMs
            }

            val estBytes = DownloadEngine.extractStreamSizeBytes(st)
                .takeIf { it > 0L }
                ?: probe?.contentLength?.takeIf { it > 0L }
                ?: 0L
            val resRank = resolutionRank(st, estBytes, isSeries)
            val isDirty = DownloadEngine.isDirtyStream(st)
            val minHealthyBytes = if (isSeries) MIN_HEALTHY_EPISODE_BYTES else MIN_HEALTHY_MOVIE_BYTES
            val isReal4kRequested = canonPrefQ == "4K" || canonPrefQ == "2160P"
            val bloatBytes = when {
                isReal4kRequested && resRank >= 2160 -> if (isSeries) 10L * 1024L * 1024L * 1024L else 18L * 1024L * 1024L * 1024L
                else -> if (isSeries) BLOAT_EPISODE_BYTES else BLOAT_MOVIE_BYTES
            }
            val isTinyJunk = estBytes in 1L until minHealthyBytes
            val isBloated = estBytes > bloatBytes

            val langMatchScore = computeLangScore(st, canonLang)
            val qualityMatchBonus = computeQualityPreferenceBonus(resRank, canonPrefQ)

            val reasons = mutableListOf<String>()
            if (isDead) reasons.add("host failed probe")
            else if (probe != null && probe.alive) reasons.add("probed ${probe.ttfbMs}ms")
            else if (learnedMs != null) reasons.add("learned ${learnedMs}ms")
            reasons.add(tier.label)
            if (st.isCustomFtp || st.isEmby) reasons.add("LAN/direct")
            if (isBloated) reasons.add("oversized")
            if (isDirty) reasons.add("CAM/dirty")

            var score = 0.0
            // 1. Dead / stale penalty (never pick dead if alive exists)
            score += if (isDead) -100_000.0 else 0.0
            if (st.fromStaleCache && probe?.alive != true) score -= 500.0

            // 2. Dirty penalty (prefer clean releases)
            if (isDirty) score -= 12_000.0
            if (isTinyJunk) score -= 4_000.0

            // 3. Transport tier (direct always ahead of HLS, HLS always ahead of embed)
            score += when (tier) {
                StreamTransportTier.DIRECT -> if (hasDirect) 8_000.0 else 0.0
                StreamTransportTier.HLS -> 3_000.0
                StreamTransportTier.EMBED -> -30_000.0
                StreamTransportTier.UNPLAYABLE -> -200_000.0
            }

            // Size tie-breaker: ALWAYS prefers reasonable/smaller over huge 18GB+ remuxes; NEVER biggest wins!
            val sizeMb = if (estBytes > 0L) estBytes / (1024.0 * 1024.0) else 1500.0
            val sizePenalty = (sizeMb / 500.0).coerceAtMost(80.0)

            when (mode) {
                PlaybackMode.FAST_START -> {
                    // Latency dominates inside tier; small healthy size is a tie-breaker, giant files penalized
                    val latencyScore = (6_000.0 - effectiveLatencyMs.coerceAtMost(5_500L)) * 1.4
                    score += latencyScore
                    if (st.isCustomFtp || st.isEmby) score += 900.0
                    score += (qualityMatchBonus * 0.6)
                    score += (langMatchScore * 0.8)
                    if (isBloated) score -= 1_600.0
                    score -= sizePenalty
                }

                PlaybackMode.HIGHEST_QUALITY -> {
                    // Resolution rank first, then fastest start, NEVER biggest size blindly
                    score += resRank * 10.0
                    val latencyScore = (5_000.0 - effectiveLatencyMs.coerceAtMost(5_000L)) * 0.9
                    score += latencyScore
                    score += langMatchScore * 0.8
                    if (st.isCustomFtp || st.isEmby) score += 400.0
                    score -= (sizePenalty * 0.25)
                }

                PlaybackMode.DATA_SAVER -> {
                    // Compact healthy encode + fast start
                    val targetSaveMb = if (isSeries) 450.0 else 1_100.0
                    val saveScore = when {
                        estBytes <= 0L -> 500.0
                        isTinyJunk -> -2_000.0
                        else -> (6_000.0 - kotlin.math.abs(sizeMb - targetSaveMb).coerceAtMost(5_000.0) - (sizeMb * 0.4))
                    }
                    score += saveScore
                    score += (5_000.0 - effectiveLatencyMs.coerceAtMost(5_000L)) * 0.7
                    score += (if (resRank in 720..1080) 450.0 else 0.0)
                    score += langMatchScore * 0.6
                }
            }

            RankedStreamCandidate(
                stream = st,
                mode = mode,
                tier = tier,
                host = host,
                effectiveLatencyMs = effectiveLatencyMs,
                estimatedBytes = estBytes,
                resolutionRank = resRank,
                score = score,
                reason = reasons.distinct().joinToString(" • "),
            )
        }.sortedWith(
            compareByDescending<RankedStreamCandidate> { it.score }
                .thenBy { it.effectiveLatencyMs }
                .thenBy { if (it.estimatedBytes > 0L) it.estimatedBytes else Long.MAX_VALUE },
        )
    }

    fun pickFastestStream(
        streams: List<ResolvedStream>,
        mode: PlaybackMode = PlaybackMode.FAST_START,
        preferredQuality: String = "auto",
        preferredLanguage: String = "auto",
        isSeries: Boolean = false,
        probeResults: Map<String, StreamProbeResult> = emptyMap(),
        failedUrls: Set<String> = emptySet(),
        hostMedians: Map<String, Long> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
    ): RankedStreamCandidate? {
        return rankCandidates(
            streams = streams,
            mode = mode,
            preferredQuality = preferredQuality,
            preferredLanguage = preferredLanguage,
            isSeries = isSeries,
            probeResults = probeResults,
            failedUrls = failedUrls,
            hostMedians = hostMedians,
            nowMs = nowMs,
        ).firstOrNull()
    }

    private fun computeQualityPreferenceBonus(resRank: Int, canonPrefQ: String?): Double {
        if (canonPrefQ == null) {
            return when {
                resRank >= 1080 -> 300.0
                resRank >= 720 -> 220.0
                else -> 80.0
            }
        }
        return when (canonPrefQ) {
            "4K", "2160P" -> when {
                resRank >= 2160 -> 700.0
                resRank >= 1080 -> 350.0
                else -> 100.0
            }
            "1080P" -> when {
                resRank == 1080 -> 700.0
                resRank == 720 -> 300.0
                else -> 120.0
            }
            "720P" -> when {
                resRank == 720 -> 700.0
                resRank == 1080 -> 280.0
                else -> 100.0
            }
            "480P" -> when {
                resRank <= 480 -> 700.0
                resRank == 720 -> 250.0
                else -> 80.0
            }
            else -> 150.0
        }
    }

    private fun computeLangScore(st: ResolvedStream, canonLang: String?): Double {
        val hasHindi = st.audioLangs.any { it.contains("Hindi", true) || it.contains("hin", true) } ||
            st.languageLabel.contains("Hindi", true) || st.isDubbed || st.isDualAudio
        val hasEnglish = st.audioLangs.any { it.contains("English", true) || it.contains("eng", true) } ||
            st.languageLabel.contains("English", true)
        val isDual = st.isDualAudio || st.isMultiAudio || (hasHindi && hasEnglish)
        return when (canonLang) {
            "HINDI", "HI" -> if (hasHindi) 450.0 else 0.0
            "ENGLISH", "EN" -> if (hasEnglish) 450.0 else 0.0
            "BOTH", "MULTI" -> when {
                isDual -> 500.0
                hasHindi || hasEnglish -> 220.0
                else -> 0.0
            }
            "BN", "BANGLA", "BENGALI" -> {
                val hasBn = st.audioLangs.any { it.contains("Bangla", true) || it.contains("Bengali", true) || it.contains("ben", true) } ||
                    st.languageLabel.contains("Bangla", true) || st.languageLabel.contains("Bengali", true)
                if (hasBn) 500.0 else 0.0
            }
            else -> if (isDual) 150.0 else 0.0
        }
    }
}
