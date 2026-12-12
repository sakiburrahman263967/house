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

    fun isDirectNonHlsVideo(stream: ResolvedStream): Boolean =
        isDirectDownloadableVideo(stream) && !stream.isHls && !stream.playableUrl.contains(".m3u8", ignoreCase = true)

    fun sourceFamilyKey(stream: ResolvedStream): String {
        val host = FastStartPicker.extractHost(stream.playableUrl)
        val q = SizeRangeReducer.canonicalQualityKey(stream.qualityBadge).lowercase(Locale.US)
        return "${stream.addonId.lowercase(Locale.US)}|$host|$q"
    }

    fun isAzNudeHdQuality(stream: ResolvedStream): Boolean {
        val n = "${stream.serverLabel} ${stream.addonLabel} ${stream.qualityBadge}"
        val u = stream.playableUrl
        return n.contains("HD", ignoreCase = true) ||
            n.contains("1080p", ignoreCase = true) ||
            n.contains("1080", ignoreCase = true) ||
            u.contains("HD", ignoreCase = true) ||
            u.contains("1080p", ignoreCase = true) ||
            u.contains("1080", ignoreCase = true)
    }

    fun filterHdOnlyStreams(streams: List<ResolvedStream>): List<ResolvedStream> {
        val hd = streams.filter { isAzNudeHdQuality(it) }
        return if (hd.isNotEmpty()) hd else streams
    }

    fun buildClipPlan(
        clip: AzNudeVideoClip,
        resolvedStreams: List<ResolvedStream>,
        preferredQuality: String = "1080p",
    ): AzNudeClipPlan {
        val directMp4 = resolvedStreams.filter { isDirectNonHlsVideo(it) }
        val hlsFallbacks = resolvedStreams.filter {
            isDirectDownloadableVideo(it) && (it.isHls || it.playableUrl.contains(".m3u8", ignoreCase = true))
        }
        if (directMp4.isNotEmpty()) {
            val hdMp4 = directMp4.filter { isAzNudeHdQuality(it) }
            val candidatePool = if (hdMp4.isNotEmpty()) hdMp4 else directMp4
            val chosen = DownloadEngine.pickBestSourceDetailed(
                streams = candidatePool,
                targetQuality = SizeRangeReducer.canonicalQualityKey(preferredQuality),
                targetLanguage = "English",
                isSeries = false,
            )?.stream ?: candidatePool.first()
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
            val hdHls = hlsFallbacks.filter { isAzNudeHdQuality(it) }
            val chosen = hdHls.firstOrNull() ?: hlsFallbacks.first()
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
            statusNote = "Page, not a video file",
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
            val streamsToUse = if (hdFiltered.isNotEmpty()) hdFiltered else resolved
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
            if (plan.clip.pageUrl == changedClipPageUrl) {
                plan.copy(
                    chosenStream = selectedStream,
                    statusNote = "Selected • ${selectedStream.qualityBadge} • $targetHost",
                    isDownloadable = isDirectDownloadableVideo(selectedStream),
                )
            } else if (plan.downloadableStreams.isEmpty()) {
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
