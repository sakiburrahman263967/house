package com.sakib.mymoviehouse.player.offline

enum class OfflineEngine { MPV, LIBVLC, MEDIA3 }
enum class FileBadge { OK, PARTIAL, BROKEN }

fun offlineEngineOrder(mpvAvailable: Boolean, media3Available: Boolean): List<OfflineEngine> = buildList {
    if (mpvAvailable) add(OfflineEngine.MPV)
    add(OfflineEngine.LIBVLC)
    if (media3Available) add(OfflineEngine.MEDIA3)
}

fun fileBadge(report: FileReport): FileBadge = when (report.playableHint) {
    PlayableHint.OK -> FileBadge.OK
    PlayableHint.PARTIAL_OK -> FileBadge.PARTIAL
    PlayableHint.BLOCKED -> FileBadge.BROKEN
}

fun shouldAttemptOfflinePlayback(report: FileReport): Boolean = report.playableHint != PlayableHint.BLOCKED

fun externalVideoMime(report: FileReport): String = report.kind.mimeType

fun partialFileBanner(report: FileReport): String {
    val missing = report.missingBytes
    return if (missing > 0L) {
        val missingText = if (missing >= 1024L * 1024L) {
            "${String.format(java.util.Locale.US, "%.1f", missing / (1024.0 * 1024.0))} MB"
        } else {
            "$missing bytes"
        }
        "Partial file: $missingText missing - playback may stop early."
    } else {
        "Partial file: size could not be confirmed - playback may stop early."
    }
}
