package com.sakib.mymoviehouse.download

import com.sakib.mymoviehouse.data.model.AzNudeVideoClip
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.playback.FastStartPicker
import java.util.Locale

data class AzNudeClipPlan(
    val clip: AzNudeVideoClip,
    val availableStreams: List<ResolvedStream>,
    val downloadableStreams: List<ResolvedStream>,
    val chosenStream: ResolvedStream?,
    val statusNote: String,
    val isDownloadable: Boolean,
    val isHlsOnly: Boolean,
)

object AzNudeBatchPlanner {

    fun isDirectDownloadableVideo(stream: ResolvedStream): Boolean {
        val url = stream.playableUrl.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return false
        }
        if (stream.isEmbed) {
            return false
        }
        // BUG 4 FIX: Reject HTML page URLs — only actual media file URLs are downloadable.
        // AzNude clip/movie/celeb pages (.html, /view/clip/, /view/movie/) must never be
        // passed to the downloader; the resolved .mp4/.m3u8 URL is required instead.
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        if (cleanPath.endsWith(".html") || cleanPath.endsWith(".htm") || cleanPath.endsWith(".php")) {
            return false
        }
        if (cleanPath.contains("/view/clip/") || cleanPath.contains("/view/movie/") ||
            cleanPath.contains("/view/celeb/") || cleanPath.contains("/view/video/")
        ) {
            return false
        }
        return true
    }

    fun isDirectNonHlsVideo(stream: ResolvedStream): Boolean {
        if (!isDirectDownloadableVideo(stream) || stream.isHls) return false
        val path = stream.playableUrl.substringBefore('?').substringBefore('#')
        return path.endsWith(".mp4", true) || path.endsWith(".m4v", true) || path.endsWith(".webm", true)
    }

    fun sourceFamilyKey(stream: ResolvedStream): String {
        val host = FastStartPicker.extractHost(stream.playableUrl)
        val q = SizeRangeReducer.canonicalQualityKey(stream.qualityBadge).lowercase(Locale.US)
        return "${stream.addonId.lowercase(Locale.US)}|$host|$q"
    }

    fun isAzNudeHdQuality(stream: ResolvedStream): Boolean {
        if (!isDirectNonHlsVideo(stream)) return false
        val hdMarker = Regex("(^|[^a-z0-9])hd([^a-z0-9]|$)|_hd[._/-]", RegexOption.IGNORE_CASE)
        return hdMarker.containsMatchIn(stream.serverLabel) || hdMarker.containsMatchIn(stream.playableUrl)
    }

    fun filterHdOnlyStreams(streams: List<ResolvedStream>): List<ResolvedStream> {
        return streams.filter { isAzNudeHdQuality(it) }
    }

    fun buildClipPlan(
        clip: AzNudeVideoClip,
        resolvedStreams: List<ResolvedStream>,
        preferredQuality: String = "1080p",
    ): AzNudeClipPlan {
        val directMp4 = resolvedStreams.filter { isDirectNonHlsVideo(it) && isAzNudeHdQuality(it) }
        val hlsFallbacks = resolvedStreams.filter {
            isDirectDownloadableVideo(it) && (it.isHls || it.playableUrl.contains(".m3u8", ignoreCase = true)) && isAzNudeHdQuality(it)
        }
        if (directMp4.isNotEmpty()) {
            val chosen = DownloadEngine.pickBestSourceDetailed(
                streams = directMp4,
                targetQuality = SizeRangeReducer.canonicalQualityKey(preferredQuality),
                targetLanguage = "English",
                isSeries = false,
            )?.stream ?: directMp4.first()
            return AzNudeClipPlan(
                clip = clip,
                availableStreams = resolvedStreams,
                downloadableStreams = directMp4 + hlsFallbacks,
                chosenStream = chosen,
                statusNote = "${chosen.qualityBadge} MP4 • ${FastStartPicker.extractHost(chosen.playableUrl)}",
                isDownloadable = true,
                isHlsOnly = false,
            )
        }
        if (hlsFallbacks.isNotEmpty()) {
            val chosen = hlsFallbacks.first()
            return AzNudeClipPlan(
                clip = clip,
                availableStreams = resolvedStreams,
                downloadableStreams = hlsFallbacks,
                chosenStream = chosen,
                statusNote = "${chosen.qualityBadge} HLS -> MP4 • ${FastStartPicker.extractHost(chosen.playableUrl)}",
                isDownloadable = true,
                isHlsOnly = true,
            )
        }
        return AzNudeClipPlan(
            clip = clip,
            availableStreams = resolvedStreams,
            downloadableStreams = emptyList(),
            chosenStream = null,
            statusNote = "No HD stream available",
            isDownloadable = false,
            isHlsOnly = false,
        )
    }

    suspend fun resolveBatchPlans(
        clips: List<AzNudeVideoClip>,
        preferredQuality: String = "1080p",
        resolver: suspend (clip: AzNudeVideoClip) -> List<ResolvedStream>,
    ): List<AzNudeClipPlan> {
        return clips.map { clip ->
            val resolved = runCatching { resolver(clip) }.getOrDefault(emptyList())
            val hdFiltered = resolved.filter { isAzNudeHdQuality(it) }
            val streamsToUse = hdFiltered
            buildClipPlan(clip, streamsToUse, preferredQuality)
        }
    }

    /**
     * AzNude multi-clip same-source following:
     * When the user switches the source on one AzNude clip, other clips automatically follow
     * the same host/quality family when available, otherwise stay marked as a different source.
     */
    fun applySourceFollowing(
        plans: List<AzNudeClipPlan>,
        changedClipPageUrl: String,
        selectedStream: ResolvedStream,
    ): List<AzNudeClipPlan> {
        val targetHost = FastStartPicker.extractHost(selectedStream.playableUrl)
        val targetQuality = SizeRangeReducer.canonicalQualityKey(selectedStream.qualityBadge)
        val targetAddon = selectedStream.addonId

        return plans.map { plan ->
            if (plan.clip.pageUrl == changedClipPageUrl && isAzNudeHdQuality(selectedStream)) {
                plan.copy(
                    chosenStream = selectedStream,
                    statusNote = "Selected • ${selectedStream.qualityBadge} • $targetHost",
                    isDownloadable = true,
                )
            } else if (plan.clip.pageUrl == changedClipPageUrl || plan.downloadableStreams.isEmpty()) {
                plan
            } else {
                val exactFamily = plan.downloadableStreams.firstOrNull { cand ->
                    FastStartPicker.extractHost(cand.playableUrl) == targetHost &&
                        SizeRangeReducer.canonicalQualityKey(cand.qualityBadge).equals(targetQuality, true)
                }
                val hostAndAddon = exactFamily ?: plan.downloadableStreams.firstOrNull { cand ->
                    FastStartPicker.extractHost(cand.playableUrl) == targetHost &&
                        cand.addonId.equals(targetAddon, true)
                }
                val sameQualityOnly = hostAndAddon ?: plan.downloadableStreams.firstOrNull { cand ->
                    SizeRangeReducer.canonicalQualityKey(cand.qualityBadge).equals(targetQuality, true)
                }
                if (hostAndAddon != null) {
                    plan.copy(
                        chosenStream = hostAndAddon,
                        statusNote = "Following ${hostAndAddon.qualityBadge} • $targetHost",
                    )
                } else if (sameQualityOnly != null) {
                    plan.copy(
                        chosenStream = sameQualityOnly,
                        statusNote = "Different source (${sameQualityOnly.qualityBadge} • ${FastStartPicker.extractHost(sameQualityOnly.playableUrl)})",
                    )
                } else {
                    val existing = plan.chosenStream ?: plan.downloadableStreams.first()
                    plan.copy(
                        chosenStream = existing,
                        statusNote = "Different source (${existing.qualityBadge} • ${FastStartPicker.extractHost(existing.playableUrl)})",
                    )
                }
            }
        }
    }
}
