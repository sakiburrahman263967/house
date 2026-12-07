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
        if (stream.isEmbed || stream.isHls || url.contains(".m3u8", ignoreCase = true)) {
            return false
        }
        return true
    }

    fun sourceFamilyKey(stream: ResolvedStream): String {
        val host = FastStartPicker.extractHost(stream.playableUrl)
        val q = SizeRangeReducer.canonicalQualityKey(stream.qualityBadge).lowercase(Locale.US)
        return "${stream.addonId.lowercase(Locale.US)}|$host|$q"
    }

    fun buildClipPlan(
        clip: AzNudeVideoClip,
        resolvedStreams: List<ResolvedStream>,
        preferredQuality: String = "1080p",
    ): AzNudeClipPlan {
        val downloadable = resolvedStreams.filter { isDirectDownloadableVideo(it) }
        if (downloadable.isNotEmpty()) {
            val chosen = DownloadEngine.pickBestSourceDetailed(
                streams = downloadable,
                targetQuality = SizeRangeReducer.canonicalQualityKey(preferredQuality),
                targetLanguage = "English",
                isSeries = false,
            )?.stream ?: downloadable.first()
            return AzNudeClipPlan(
                clip = clip,
                availableStreams = resolvedStreams,
                downloadableStreams = downloadable,
                chosenStream = chosen,
                statusNote = "${chosen.qualityBadge} MP4 • ${FastStartPicker.extractHost(chosen.playableUrl)}",
                isDownloadable = true,
                isHlsOnly = false,
            )
        }
        val hasHls = resolvedStreams.any {
            it.isHls || it.playableUrl.contains(".m3u8", ignoreCase = true)
        }
        val reason = if (hasHls) {
            "Streaming only - not downloadable"
        } else {
            "Could not find the video file on this page"
        }
        return AzNudeClipPlan(
            clip = clip,
            availableStreams = resolvedStreams,
            downloadableStreams = emptyList(),
            chosenStream = null,
            statusNote = reason,
            isDownloadable = false,
            isHlsOnly = hasHls,
        )
    }

    suspend fun resolveBatchPlans(
        clips: List<AzNudeVideoClip>,
        preferredQuality: String = "1080p",
        resolver: suspend (clip: AzNudeVideoClip) -> List<ResolvedStream>,
    ): List<AzNudeClipPlan> {
        return clips.map { clip ->
            val resolved = runCatching { resolver(clip) }.getOrDefault(emptyList())
            buildClipPlan(clip, resolved, preferredQuality)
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
