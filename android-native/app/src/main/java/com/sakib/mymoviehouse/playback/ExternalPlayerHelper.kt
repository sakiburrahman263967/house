package com.sakib.mymoviehouse.playback

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.sakib.mymoviehouse.download.MediaContainerDetector
import com.sakib.mymoviehouse.util.AppLogger
import java.io.File

data class ExternalLaunchResult(
    val launched: Boolean,
    val message: String,
)

object ExternalPlayerHelper {

    fun isLocalPathOrFileUri(urlOrPath: String): Boolean {
        val trimmed = urlOrPath.trim()
        return trimmed.startsWith("/") || trimmed.startsWith("file://", ignoreCase = true)
    }

    fun resolveLocalFile(urlOrPath: String): File? {
        val trimmed = urlOrPath.trim()
        return when {
            trimmed.startsWith("/") -> File(trimmed)
            trimmed.startsWith("file://", ignoreCase = true) -> {
                val path = runCatching { Uri.parse(trimmed).path }.getOrNull().orEmpty()
                if (path.isNotBlank()) File(path) else null
            }
            else -> null
        }
    }

    fun launchVideo(context: Context, rawUrlOrPath: String, titleHint: String? = null): ExternalLaunchResult {
        val clean = rawUrlOrPath.trim()
        if (clean.isBlank()) {
            return ExternalLaunchResult(false, "No playable video URI")
        }

        val uri: Uri
        val mimeHintName: String
        if (clean.startsWith("content://", ignoreCase = true)) {
            uri = Uri.parse(clean)
            mimeHintName = context.contentResolver.getType(uri)?.let { resolvedMime ->
                if (resolvedMime.startsWith("video/") || resolvedMime.startsWith("image/")) {
                    // Use direct resolver MIME when available
                    return launchIntent(context, uri, resolvedMime, titleHint)
                }
                titleHint ?: clean
            } ?: (titleHint ?: clean)
        } else if (isLocalPathOrFileUri(clean)) {
            val file = resolveLocalFile(clean)
                ?: return ExternalLaunchResult(false, "Invalid local file path")
            if (!file.exists() || !file.canRead()) {
                return ExternalLaunchResult(false, "File not found on storage")
            }
            uri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrElse { err ->
                AppLogger.dlWarn("FileProvider uri build failed: ${err.message}")
                return ExternalLaunchResult(false, "Cannot share file with external player")
            }
            mimeHintName = file.name
        } else {
            uri = Uri.parse(clean)
            mimeHintName = clean
        }

        val mime = MediaContainerDetector.mimeTypeForFileName(mimeHintName)
        return launchIntent(context, uri, mime, titleHint)
    }

    private fun launchIntent(
        context: Context,
        uri: Uri,
        mimeType: String,
        titleHint: String?,
    ): ExternalLaunchResult {
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!titleHint.isNullOrBlank()) {
                putExtra("title", titleHint)
            }
        }
        val chooser = Intent.createChooser(viewIntent, "Open with external player").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(chooser)
            ExternalLaunchResult(true, "Opening external player...")
        } catch (_: ActivityNotFoundException) {
            ExternalLaunchResult(false, "No external video player app installed")
        } catch (e: Exception) {
            AppLogger.dlWarn("External player launch failed: ${e.message}")
            ExternalLaunchResult(false, e.localizedMessage ?: "Failed to launch external player")
        }
    }
}
