package com.sakib.mymoviehouse.player.offline

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.sakib.mymoviehouse.download.DownloadManager
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import java.io.File

object OfflinePlayer {
    fun openUri(
        context: Context,
        uri: Uri,
        title: String,
        navigate: (String) -> Unit,
    ): FileReport? {
        val report = runCatching { FileDoctor.inspect(context, uri.toString()) }.getOrElse {
            DownloadManager.emitSnackbar("File inspection failed: ${it.localizedMessage ?: it.javaClass.simpleName}")
            return null
        }
        if (!shouldAttemptOfflinePlayback(report)) {
            val reason = report.problems.firstOrNull { it.blocking }?.message ?: "Not a playable video file"
            DownloadManager.emitSnackbar("$reason (Detected: ${report.kind.formatLabel})")
            return report
        }
        if (report.playableHint == PlayableHint.PARTIAL_OK) DownloadManager.emitSnackbar(partialFileBanner(report))
        navigate(buildPlayerRoute(uri.toString(), title))
        return report
    }

    fun open(
        context: Context,
        item: DownloadItemEntity,
        forceAllowVideo: Boolean = false,
        navigate: (String) -> Unit,
    ): FileReport? {
        val source = sourceFor(context, item)
        if (!isReadableSource(context, source)) {
            DownloadManager.emitSnackbar("File not found (moved or deleted). Re-download it to play offline.")
            return null
        }

        val report = runCatching {
            FileDoctor.inspect(context, source, item.totalBytes.takeIf { it > 0L })
        }.getOrElse {
            DownloadManager.emitSnackbar("File inspection failed: ${it.localizedMessage ?: it.javaClass.simpleName}")
            return null
        }
        if (report.playableHint == PlayableHint.BLOCKED) {
            val reason = report.problems.firstOrNull { it.blocking }?.message ?: "Not a playable video file"
            val canAttemptForced = forceAllowVideo && !report.kind.isErrorPage && report.kind.isPlayableMedia && report.sizeBytes > 0L
            if (canAttemptForced) {
                DownloadManager.emitSnackbar("Attempting playback despite warning: $reason")
            } else {
                DownloadManager.emitSnackbar("$reason (Detected: ${report.kind.formatLabel}). Open File info for details.")
                return report
            }
        } else if (report.playableHint == PlayableHint.PARTIAL_OK) {
            DownloadManager.emitSnackbar(partialFileBanner(report))
        }

        val playUri = if (source.startsWith("content://", true) || source.startsWith("file://", true)) {
            source
        } else {
            Uri.fromFile(File(source)).toString()
        }
        navigate(buildPlayerRoute(playUri, item.title, item.type, item.episodeLabel.orEmpty()))
        return report
    }

    fun openWithAnotherApp(context: Context, source: String, report: FileReport): String? {
        if (report.kind.mimeType == "application/octet-stream") return "No video MIME type is available for this file."
        return runCatching {
            val uri = when {
                source.startsWith("content://", ignoreCase = true) -> Uri.parse(source)
                source.startsWith("file://", ignoreCase = true) -> {
                    val file = File(Uri.parse(source).path.orEmpty())
                    if (!file.exists()) return "File not found (moved or deleted)."
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }
                else -> {
                    val file = File(source)
                    if (!file.exists()) return "File not found (moved or deleted)."
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, report.kind.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open video with"))
            null
        }.getOrElse { it.localizedMessage ?: "No installed app can open this file." }
    }

    private fun buildPlayerRoute(uri: String, title: String, mediaType: String = "movie", episode: String = ""): String = buildString {
        append("player?url=").append(Uri.encode(uri))
        append("&rawUrl=").append(Uri.encode(uri))
        append("&headers=")
        append("&title=").append(Uri.encode(title.ifBlank { "Offline Video" }))
        append("&preferMpv=true&live=false")
        append("&mediaType=").append(Uri.encode(mediaType))
        append("&ep=").append(Uri.encode(episode))
        append("&resumeMs=0")
    }

    fun sourceFor(context: Context, item: DownloadItemEntity): String {
        val candidates = listOfNotNull(
            item.finalUri?.takeIf { it.isNotBlank() },
            item.finalPath?.takeIf { it.isNotBlank() },
            item.targetFilePath.takeIf { it.isNotBlank() },
            item.partFilePath.takeIf { it.isNotBlank() },
        )
        return candidates.firstOrNull { isReadableSource(context, it) } ?: candidates.firstOrNull().orEmpty()
    }

    fun isReadableSource(context: Context, source: String): Boolean = runCatching {
        when {
            source.startsWith("content://", ignoreCase = true) ->
                context.contentResolver.openAssetFileDescriptor(Uri.parse(source), "r")?.use { it.length != 0L } == true
            source.startsWith("file://", ignoreCase = true) -> File(Uri.parse(source).path.orEmpty()).let { it.isFile && it.length() > 0L }
            else -> File(source).let { it.isFile && it.length() > 0L }
        }
    }.getOrDefault(false)
}
