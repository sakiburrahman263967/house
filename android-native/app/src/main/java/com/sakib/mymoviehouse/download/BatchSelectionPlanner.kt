package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.remote.ResolvedStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure Kotlin stop-decision policy for DownloadService so background queue continuations
 * and unit tests share one authoritative rule with zero Android framework dependencies.
 */
object DownloadServiceStopPolicy {
    fun shouldStopService(
        isQueueProcessing: Boolean,
        activeDownloadCount: Int,
        pendingDbCount: Int,
    ): Boolean {
        return !isQueueProcessing && activeDownloadCount <= 0 && pendingDbCount <= 0
    }
}

/**
 * Pure Kotlin batch & single-item source selection planner (zero Android types).
 *
 * Enforces Stage 1 rules:
 * - Direct HTTP/HTTPS downloadable sources only (never embed/HLS/torrent)
 * - Clean filter (rejects CAM/HDCAM/TS/SCR/sample/hardcoded subs unless nothing else exists)
 * - Exact quality matching (never silently substitutes another quality, except a
 *   fake 4K label, which falls back to the best genuine quality; suggests [nextBestQuality])
 * - Quality Truth verification (flags misleading 4K tags far below genuine 4K window)
 * - Per-quality MB size range with closest-fallback vs strict skip
 * - Source type scoring (BluRay > WEB-DL > WEBRip) + direct link + addon order + middle-of-range proximity
 * - Unknown sizes allowed when not strict, ranked lower than known in-range sources
 * - Season release-family consistency via bingeGroup or release group ("different source" flag)
 * - >3x episode size variance warning & total vs free-space reporting
 */
object BatchSelectionPlanner {

    private const val MIB_BYTES = 1024L * 1024L
    private const val GIB_BYTES = 1024.0 * 1024.0 * 1024.0

    data class SelectionInput(
        val episodes: List<EpisodeInput>,
        val selectedQuality: String,
        val targetLanguage: String,
        val minSizeMb: Int,
        val maxSizeMb: Int,
        val limitSize: Boolean,
        val strictSize: Boolean,
        val freeSpaceBytes: Long,
        val isSeries: Boolean = true,
    )

    data class EpisodeInput(
        val episodeId: String,
        val seasonNumber: Int,
        val episodeNumber: Int,
        val title: String,
        val candidates: List<CandidateSource>,
        val fetchState: String = "LOADED",
        val fetchError: String? = null,
    )

    data class CandidateSource(
        val id: String,
        val url: String,
        val serverLabel: String,
        val qualityLabel: String,
        val detailsText: String,
        val sizeBytes: Long,
        val languageLabel: String = "",
        val audioLangs: List<String> = emptyList(),
        val isDualAudio: Boolean = false,
        val isMultiAudio: Boolean = false,
        val isDubbed: Boolean = false,
        val bingeGroup: String? = null,
        val releaseGroup: String? = null,
        val addonId: String = "",
        val addonOrderIndex: Int = 0,
        val isDirect: Boolean = true,
        val isPlayable: Boolean = true,
        val isDownloadable: Boolean = true,
        val isEmbed: Boolean = false,
        val isHls: Boolean = false,
        val isTorrent: Boolean = false,
    ) {
        val parsedSourceType: String
            get() = detectSourceType("$serverLabel $detailsText $url")
    }

    data class EpisodeChoice(
        val episodeId: String,
        val seasonNumber: Int,
        val episodeNumber: Int,
        val title: String,
        val chosen: CandidateSource?,
        val whyPicked: String,
        val skipReason: String? = null,
        val outsideRange: Boolean = false,
        val differentSource: Boolean = false,
        val unknownSize: Boolean = false,
        val labelledButTooSmall: Boolean = false,
        val qualityWarning: String? = null,
        val resolvedQuality: String = "",
        val sourceType: String = "Direct",
        val sizeBytes: Long = 0L,
        val allDownloadable: List<CandidateSource> = emptyList(),
    )

    data class BatchPlanSummary(
        val choices: List<EpisodeChoice>,
        val selectedCount: Int,
        val enqueuedCount: Int,
        val skippedCount: Int,
        val inRangeCount: Int,
        val outRangeCount: Int,
        val totalEstimatedBytes: Long,
        val freeSpaceBytes: Long,
        val insufficientSpace: Boolean,
        val spaceWarning: String?,
        val sizeVarianceWarning: Boolean,
        val sizeVarianceMessage: String?,
        val nextBestQuality: String?,
        val dominantFamily: String?,
    )

    private val dirtyRegex = Regex(
        "\\b(CAM|HDCAM|HD-CAM|TS|HDTS|HD-TS|TELESYNC|TELECINE|SCREENER|SCR|DVDSCR|WORKPRINT|SAMPLE|HARDSUB|HARDSUBS|HC-RIP|HCRip|LOWCAM)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val resRegex = Regex("\\b(2160p|4k|uhd|1440p|2k|1080p|fhd|720p|480p|360p|sd)\\b", RegexOption.IGNORE_CASE)
    private val sizeRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*(GB|GiB|MB|MiB|KB|KiB)\\b", RegexOption.IGNORE_CASE)
    private val bitrateRegex = Regex("~?[\\d.]+\\s*[KMGT]?bps", RegexOption.IGNORE_CASE)
    private val bracketGroupRegex = Regex("\\[([A-Za-z0-9._-]{2,24})\\]")
    private val suffixGroupRegex = Regex("-([A-Za-z0-9]{2,16})(?:\\.(?:mkv|mp4|avi|mov))?(?:\\s|\\||•|$)", RegexOption.IGNORE_CASE)
    private val ignoredGroups = setOf(
        "x264", "x265", "h264", "h265", "hevc", "avc", "av1", "10bit", "8bit",
        "web", "dl", "rip", "webrip", "webdl", "bluray", "bdrip", "hdrip", "brrip",
        "aac", "ac3", "eac3", "ddp", "dd5", "dts", "atmos", "truehd", "5", "1", "7",
        "1080p", "720p", "480p", "2160p", "4k", "hdr", "hdr10", "dv", "esub", "esubs",
        "hindi", "english", "dual", "multi", "mkv", "mp4", "avi",
    )

    fun canonicalQuality(raw: String): String {
        val q = raw.trim().uppercase(Locale.US)
        return when {
            q.contains("4K") || q.contains("2160") || q.contains("UHD") -> "4K"
            q.contains("1080") || q.contains("FHD") -> "1080p"
            q.contains("720") || q == "HD" -> "720p"
            q.contains("480") || q.contains("360") || q.contains("SD") -> "480p"
            else -> "1080p"
        }
    }

    fun detectSourceType(text: String): String {
        val lower = text.lowercase(Locale.US)
        return when {
            lower.contains("remux") -> "BluRay Remux"
            lower.contains("bluray") || lower.contains("blu-ray") || lower.contains("bdrip") || lower.contains("brrip") -> "BluRay"
            lower.contains("web-dl") || lower.contains("webdl") -> "WEB-DL"
            lower.contains("webrip") || lower.contains("web-rip") -> "WEBRip"
            lower.contains("hdtv") -> "HDTV"
            else -> "Direct"
        }
    }

    private fun sourceTypeScore(sourceType: String): Int = when {
        sourceType.startsWith("BluRay", ignoreCase = true) -> 90
        sourceType.equals("WEB-DL", ignoreCase = true) -> 65
        sourceType.equals("WEBRip", ignoreCase = true) -> 40
        sourceType.equals("HDTV", ignoreCase = true) -> 25
        else -> 15
    }

    fun extractSizeBytes(candidate: CandidateSource): Long {
        if (candidate.sizeBytes > 0L) return candidate.sizeBytes
        val cleaned = "${candidate.detailsText} ${candidate.serverLabel} ${candidate.url.substringAfterLast('/')}"
            .replace(bitrateRegex, "")
        val match = sizeRegex.find(cleaned) ?: return 0L
        val num = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val unit = match.groupValues[2].uppercase(Locale.US)
        return when {
            unit.startsWith("G") -> (num * 1024.0 * 1024.0 * 1024.0).toLong()
            unit.startsWith("M") -> (num * 1024.0 * 1024.0).toLong()
            unit.startsWith("K") -> (num * 1024.0).toLong()
            else -> 0L
        }
    }

    /**
     * Determines the parsed resolution from filename/details/bingeGroup first, falling back to label,
     * and flags misleading 4K tags far below genuine 4K window (e.g. 1.9 GB labelled 4K).
     */
    fun inspectQuality(
        candidate: CandidateSource,
        sizeBytes: Long,
        isSeries: Boolean,
    ): Triple<String, Boolean, String?> {
        val textBlob = listOfNotNull(
            candidate.detailsText,
            candidate.url.substringAfterLast('/').substringBefore('?'),
            candidate.bingeGroup,
        ).joinToString(" ")
        val parsedHints = resRegex.findAll(textBlob).map { canonicalQuality(it.value) }.toList()
        val labelQ = canonicalQuality(candidate.qualityLabel)
        val parsedQ = parsedHints.firstOrNull() ?: labelQ

        val min4KBytes = if (isSeries) (2.0 * GIB_BYTES).toLong() else (4.0 * GIB_BYTES).toLong()
        val claims4K = parsedQ == "4K" || labelQ == "4K"
        val tooSmallFor4K = claims4K && sizeBytes > 0L && sizeBytes < min4KBytes
        if (tooSmallFor4K) {
            val gbStr = String.format(Locale.US, "%.1f", sizeBytes / GIB_BYTES)
            val warning = "labelled 4K, only $gbStr GB - maybe not real 4K"
            return Triple("4K", true, warning)
        }
        return Triple(parsedQ, false, null)
    }

    fun isDirty(candidate: CandidateSource): Boolean {
        val text = "${candidate.qualityLabel} ${candidate.serverLabel} ${candidate.detailsText} ${candidate.url.substringAfterLast('/')}"
        return dirtyRegex.containsMatchIn(text)
    }

    fun releaseFamilyOf(candidate: CandidateSource): String? {
        candidate.bingeGroup?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        candidate.releaseGroup?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        val sources = listOf(candidate.detailsText, candidate.url.substringAfterLast('/').substringBefore('?'))
        for (src in sources) {
            bracketGroupRegex.findAll(src).forEach { m ->
                val tok = m.groupValues[1].trim()
                if (tok.lowercase(Locale.US) !in ignoredGroups && !tok.all { it.isDigit() }) return tok
            }
            suffixGroupRegex.findAll(src).forEach { m ->
                val tok = m.groupValues[1].trim()
                if (tok.lowercase(Locale.US) !in ignoredGroups && !tok.all { it.isDigit() }) return tok
            }
        }
        return candidate.addonId.takeIf { it.isNotBlank() }
    }

    fun fromResolvedStream(st: ResolvedStream, addonOrderIndex: Int = 0): CandidateSource {
        return CandidateSource(
            id = st.playableUrl,
            url = st.playableUrl,
            serverLabel = st.serverLabel,
            qualityLabel = st.qualityBadge,
            detailsText = st.detailsLine,
            sizeBytes = DownloadEngine.extractStreamSizeBytes(st),
            languageLabel = st.languageLabel,
            audioLangs = st.audioLangs,
            isDualAudio = st.isDualAudio,
            isMultiAudio = st.isMultiAudio,
            isDubbed = st.isDubbed,
            bingeGroup = st.bingeGroup,
            releaseGroup = DownloadEngine.extractReleaseGroup(st),
            addonId = st.addonId,
            addonOrderIndex = addonOrderIndex,
            isDirect = st.isDirect,
            isPlayable = st.isPlayable,
            isDownloadable = st.isDownloadable,
            isEmbed = st.isEmbed,
            isHls = st.isHls,
            isTorrent = !st.infoHash.isNullOrBlank() || st.modeBadge.equals("Torrent", ignoreCase = true),
        )
    }

    fun plan(input: SelectionInput): BatchPlanSummary {
        if (input.episodes.isEmpty()) {
            return BatchPlanSummary(
                choices = emptyList(),
                selectedCount = 0,
                enqueuedCount = 0,
                skippedCount = 0,
                inRangeCount = 0,
                outRangeCount = 0,
                totalEstimatedBytes = 0L,
                freeSpaceBytes = input.freeSpaceBytes,
                insufficientSpace = false,
                spaceWarning = null,
                sizeVarianceWarning = false,
                sizeVarianceMessage = null,
                nextBestQuality = null,
                dominantFamily = null,
            )
        }

        val targetQ = canonicalQuality(input.selectedQuality)
        val minBytes = input.minSizeMb.coerceAtLeast(50).toLong() * MIB_BYTES
        val maxBytes = maxOf(minBytes + MIB_BYTES, input.maxSizeMb.toLong() * MIB_BYTES)
        val midBytes = ((minBytes + maxBytes) / 2L).coerceAtLeast(1L)

        // Determine dominant release family across episodes matching targetQ
        val familyCoverage = linkedMapOf<String, MutableSet<String>>()
        val availableOtherQualities = linkedMapOf<String, Int>()

        input.episodes.forEach { ep ->
            val downloadable = downloadableOnly(ep.candidates)
            downloadable.forEach { c ->
                val sz = extractSizeBytes(c)
                val (parsedQ, _, _) = inspectQuality(c, sz, input.isSeries)
                availableOtherQualities[parsedQ] = (availableOtherQualities[parsedQ] ?: 0) + 1
                if (parsedQ.equals(targetQ, ignoreCase = true)) {
                    releaseFamilyOf(c)?.let { fam ->
                        familyCoverage.getOrPut(fam.lowercase(Locale.US)) { linkedSetOf() }.add(ep.episodeId)
                    }
                }
            }
        }

        val dominantKey = familyCoverage.maxByOrNull { it.value.size }
            ?.key
            ?.takeIf { (familyCoverage[it]?.size ?: 0) >= 2 }
        val dominantFamilyDisplay = dominantKey?.let { key ->
            input.episodes.asSequence()
                .flatMap { downloadableOnly(it.candidates).asSequence() }
                .mapNotNull { releaseFamilyOf(it) }
                .firstOrNull { it.equals(key, ignoreCase = true) }
                ?: key
        }

        val choices = input.episodes.map { ep ->
            planSingleEpisode(
                ep = ep,
                targetQ = targetQ,
                targetLang = input.targetLanguage,
                minBytes = minBytes,
                maxBytes = maxBytes,
                midBytes = midBytes,
                limitSize = input.limitSize,
                strictSize = input.strictSize,
                isSeries = input.isSeries,
                dominantFamily = dominantFamilyDisplay,
            )
        }

        val chosenSizes = choices.mapNotNull { ch ->
            if (ch.chosen != null && ch.sizeBytes > 0L) ch.sizeBytes else null
        }
        val maxSz = chosenSizes.maxOrNull() ?: 0L
        val minSz = chosenSizes.minOrNull() ?: 0L
        val varianceWarn = chosenSizes.size >= 2 && minSz > 0L && (maxSz.toDouble() / minSz.toDouble()) > 3.0
        val varianceMsg = if (varianceWarn) {
            "Episode sizes differ >3x (${formatMbOrGb(minSz)} to ${formatMbOrGb(maxSz)})"
        } else null

        val totalEstBytes = choices.filter { it.chosen != null }.sumOf { it.sizeBytes }
        val insufficientSpace = input.freeSpaceBytes > 0L && totalEstBytes > input.freeSpaceBytes
        val spaceWarning = if (insufficientSpace) {
            "Not enough free space: need ${formatMbOrGb(totalEstBytes)}, free ${formatMbOrGb(input.freeSpaceBytes)}"
        } else null

        val qualityPriority = listOf("1080p", "720p", "4K", "480p")
        val nextBest = if (choices.all { it.chosen == null }) {
            qualityPriority.firstOrNull { q -> q != targetQ && (availableOtherQualities[q] ?: 0) > 0 }
        } else null

        return BatchPlanSummary(
            choices = choices,
            selectedCount = choices.size,
            enqueuedCount = choices.count { it.chosen != null },
            skippedCount = choices.count { it.chosen == null },
            inRangeCount = choices.count { it.chosen != null && !it.outsideRange },
            outRangeCount = choices.count { it.outsideRange },
            totalEstimatedBytes = totalEstBytes,
            freeSpaceBytes = input.freeSpaceBytes,
            insufficientSpace = insufficientSpace,
            spaceWarning = spaceWarning,
            sizeVarianceWarning = varianceWarn,
            sizeVarianceMessage = varianceMsg,
            nextBestQuality = nextBest,
            dominantFamily = dominantFamilyDisplay,
        )
    }

    private fun downloadableOnly(candidates: List<CandidateSource>): List<CandidateSource> {
        return candidates.filter { c ->
            val u = c.url.trim()
            val isHttp = u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)
            isHttp && c.isPlayable && c.isDownloadable && !c.isEmbed && !c.isHls && !c.isTorrent &&
                !u.contains(".m3u8", ignoreCase = true) && !u.startsWith("magnet:", ignoreCase = true)
        }
    }

    private fun planSingleEpisode(
        ep: EpisodeInput,
        targetQ: String,
        targetLang: String,
        minBytes: Long,
        maxBytes: Long,
        midBytes: Long,
        limitSize: Boolean,
        strictSize: Boolean,
        isSeries: Boolean,
        dominantFamily: String?,
    ): EpisodeChoice {
        val downloadable = downloadableOnly(ep.candidates)
        if (downloadable.isEmpty()) {
            val reason = when {
                ep.fetchState == "TIMEOUT" -> "Timed out - Retry"
                ep.fetchState == "ERROR" -> ep.fetchError ?: "Error loading sources"
                ep.candidates.any { it.isEmbed || it.isHls || it.isTorrent } -> "No downloadable source (only embed/HLS)"
                else -> "No source"
            }
            return EpisodeChoice(
                episodeId = ep.episodeId,
                seasonNumber = ep.seasonNumber,
                episodeNumber = ep.episodeNumber,
                title = ep.title,
                chosen = null,
                whyPicked = reason,
                skipReason = reason,
            )
        }

        // Strict Quality matching: NEVER silently pick another quality.
        // One exception — Quality Truth: a "4K" label far below the genuine
        // 4K size window is not real 4K. If every 4K match is fake, fall back
        // to the best genuine quality available (1080p, then 720p, then 480p)
        // instead of downloading a mislabelled file. A fake 4K is only kept
        // when nothing else exists (sole fallback, with its warning).
        val qualityMatches = downloadable.filter { c ->
            val sz = extractSizeBytes(c)
            val (parsedQ, _, _) = inspectQuality(c, sz, isSeries)
            parsedQ.equals(targetQ, ignoreCase = true)
        }
        val effectiveMatches = run {
            if (!targetQ.equals("4K", ignoreCase = true) || qualityMatches.isEmpty()) {
                return@run qualityMatches
            }
            val genuine = qualityMatches.filter { c ->
                val sz = extractSizeBytes(c)
                val (_, tooSmall, _) = inspectQuality(c, sz, isSeries)
                !tooSmall
            }
            if (genuine.isNotEmpty()) return@run genuine
            val fallbackQ = listOf("1080p", "720p", "480p").firstOrNull { q ->
                downloadable.any { c ->
                    val sz = extractSizeBytes(c)
                    val (parsedQ, _, _) = inspectQuality(c, sz, isSeries)
                    parsedQ.equals(q, ignoreCase = true)
                }
            }
            if (fallbackQ != null) {
                downloadable.filter { c ->
                    val sz = extractSizeBytes(c)
                    val (parsedQ, _, _) = inspectQuality(c, sz, isSeries)
                    parsedQ.equals(fallbackQ, ignoreCase = true)
                }
            } else qualityMatches
        }
        if (effectiveMatches.isEmpty()) {
            val reason = "No $targetQ source (different quality available)"
            return EpisodeChoice(
                episodeId = ep.episodeId,
                seasonNumber = ep.seasonNumber,
                episodeNumber = ep.episodeNumber,
                title = ep.title,
                chosen = null,
                whyPicked = reason,
                skipReason = reason,
                allDownloadable = downloadable,
            )
        }

        // Clean filter: reject CAM/TS/SCR/sample/hardcoded subs unless nothing else exists
        val clean = effectiveMatches.filterNot(::isDirty)
        val poolAfterDirty = clean.ifEmpty { effectiveMatches }

        // Language preference filter
        val langMatched = poolAfterDirty.filter { matchesLanguage(it, targetLang) }
        val workingPool = langMatched.ifEmpty { poolAfterDirty }

        data class Scored(
            val candidate: CandidateSource,
            val sizeBytes: Long,
            val unknownSize: Boolean,
            val inRange: Boolean,
            val labelledTooSmall: Boolean,
            val warning: String?,
            val resolvedQ: String,
            val srcType: String,
            val family: String?,
            val score: Int,
        )

        val scored = workingPool.map { c ->
            val sz = extractSizeBytes(c)
            val unknownSz = sz <= 0L
            val (resolvedQ, tooSmall4K, qWarn) = inspectQuality(c, sz, isSeries)
            val inRange = if (!limitSize) {
                true
            } else if (unknownSz) {
                !strictSize
            } else {
                sz in minBytes..maxBytes
            }

            var score = 0
            val srcType = c.parsedSourceType
            score += sourceTypeScore(srcType)
            if (c.isDirect) score += 45
            score += (20 - c.addonOrderIndex.coerceIn(0, 20))

            if (matchesLanguage(c, targetLang)) score += 90
            // "Both" means Hindi AND English: a dual/multi-audio source delivers
            // both, so it must beat a single-language source on an equal footing.
            if (targetLang.equals("Both", ignoreCase = true) && (c.isDualAudio || c.isMultiAudio)) score += 90
            if (!isDirty(c)) score += 120
            if (tooSmall4K) score -= 240

            val fam = releaseFamilyOf(c)
            if (!dominantFamily.isNullOrBlank() && fam.equals(dominantFamily, ignoreCase = true)) {
                score += 85
            }

            if (unknownSz) {
                // Allowed, but ranked clearly lower than known in-range sources
                score -= 60
            } else if (sz in minBytes..maxBytes) {
                val distRatio = abs(sz - midBytes).toDouble() / midBytes.coerceAtLeast(1L).toDouble()
                val middleBonus = ((1.0 - distRatio.coerceAtMost(1.0)) * 80.0).roundToInt()
                score += 240 + middleBonus
            } else {
                // Closest out-of-range tie-breaker
                val distFromRange = if (sz < minBytes) (minBytes - sz) else (sz - maxBytes)
                val penalty = ((distFromRange.toDouble() / GIB_BYTES) * 20.0).roundToInt().coerceIn(5, 180)
                score -= (100 + penalty)
            }

            Scored(
                candidate = c,
                sizeBytes = sz,
                unknownSize = unknownSz,
                inRange = inRange,
                labelledTooSmall = tooSmall4K,
                warning = qWarn,
                resolvedQ = resolvedQ,
                srcType = srcType,
                family = fam,
                score = score,
            )
        }

        val inRangePool = scored.filter { it.inRange && !it.unknownSize }
        val knownOrUnknownInRange = scored.filter { it.inRange }
        val winner = when {
            inRangePool.isNotEmpty() -> inRangePool.maxByOrNull { it.score }!!
            limitSize && strictSize -> {
                val closest = scored.maxByOrNull { it.score }!!
                val sizeMb = closest.sizeBytes / MIB_BYTES
                val reason = if (closest.unknownSize) {
                    "Unknown size (strict size ON)"
                } else {
                    "Outside size range: ${sizeMb} MB (strict)"
                }
                return EpisodeChoice(
                    episodeId = ep.episodeId,
                    seasonNumber = ep.seasonNumber,
                    episodeNumber = ep.episodeNumber,
                    title = ep.title,
                    chosen = null,
                    whyPicked = reason,
                    skipReason = reason,
                    outsideRange = true,
                    unknownSize = closest.unknownSize,
                    labelledButTooSmall = closest.labelledTooSmall,
                    qualityWarning = closest.warning,
                    resolvedQuality = closest.resolvedQ,
                    sourceType = closest.srcType,
                    sizeBytes = closest.sizeBytes,
                    allDownloadable = downloadable,
                )
            }
            knownOrUnknownInRange.isNotEmpty() -> knownOrUnknownInRange.maxByOrNull { it.score }!!
            else -> scored.maxByOrNull { it.score }!!
        }

        val outside = limitSize && !winner.unknownSize && winner.sizeBytes !in minBytes..maxBytes
        val diffSource = !dominantFamily.isNullOrBlank() &&
            !winner.family.isNullOrBlank() &&
            !winner.family.equals(dominantFamily, ignoreCase = true)

        val whyParts = mutableListOf<String>()
        if (winner.warning != null) {
            whyParts.add(winner.warning)
        } else if (outside) {
            whyParts.add("Outside size range: ${winner.sizeBytes / MIB_BYTES} MB")
        } else if (winner.unknownSize) {
            whyParts.add("Size unknown (allowed)")
        } else {
            whyParts.add("${winner.srcType} • ${formatMbOrGb(winner.sizeBytes)} in range")
        }
        if (diffSource) {
            whyParts.add("different source")
        }

        return EpisodeChoice(
            episodeId = ep.episodeId,
            seasonNumber = ep.seasonNumber,
            episodeNumber = ep.episodeNumber,
            title = ep.title,
            chosen = winner.candidate,
            whyPicked = whyParts.joinToString(" • "),
            skipReason = null,
            outsideRange = outside,
            differentSource = diffSource,
            unknownSize = winner.unknownSize,
            labelledButTooSmall = winner.labelledTooSmall,
            qualityWarning = winner.warning,
            resolvedQuality = winner.resolvedQ,
            sourceType = winner.srcType,
            sizeBytes = winner.sizeBytes,
            allDownloadable = downloadable,
        )
    }

    private fun matchesLanguage(c: CandidateSource, targetLang: String): Boolean {
        val hasHindi = c.audioLangs.any { it.contains("Hindi", true) || it.contains("hin", true) } ||
            c.languageLabel.contains("Hindi", true) || c.isDubbed || c.isDualAudio
        val hasEng = c.audioLangs.any { it.contains("English", true) || it.contains("eng", true) } ||
            c.languageLabel.contains("English", true)
        val isDual = c.isDualAudio || c.isMultiAudio || (hasHindi && hasEng)
        return when (targetLang.uppercase(Locale.US)) {
            "HINDI" -> hasHindi
            "ENGLISH" -> hasEng
            "BOTH" -> isDual || (hasHindi || hasEng)
            else -> true
        }
    }

    private fun formatMbOrGb(bytes: Long): String {
        if (bytes <= 0L) return "Unknown"
        val gb = bytes / GIB_BYTES
        return if (gb >= 1.0) {
            String.format(Locale.US, "%.2f GB", gb)
        } else {
            String.format(Locale.US, "%d MB", bytes / MIB_BYTES)
        }
    }
}
