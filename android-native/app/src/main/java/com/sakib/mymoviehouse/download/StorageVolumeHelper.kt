package com.sakib.mymoviehouse.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import androidx.core.content.ContextCompat
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.download.db.DownloadDatabase
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.util.AppLogger
import java.io.File
import java.util.Locale

enum class SaveLocationType(val prefValue: String) {
    APP_PRIMARY("APP_PRIMARY"),
    APP_SD("APP_SD"),
    SAF("SAF");

    companion object {
        fun fromPref(raw: String?): SaveLocationType =
            entries.firstOrNull { it.prefValue.equals(raw, ignoreCase = true) } ?: APP_PRIMARY
    }
}

data class AppStorageVolume(
    val type: SaveLocationType,
    val label: String,
    val directory: File,
    val freeBytes: Long,
    val totalBytes: Long,
)

data class SafCheckResult(
    val hasPermission: Boolean,
    val accessible: Boolean,
    val freeBytes: Long,
    val folderDisplayName: String,
    val isPrimaryVolume: Boolean,
    val errorReason: String? = null,
)

sealed interface ResolvedSaveLocation {
    data class Available(
        val type: SaveLocationType,
        val stagingDir: File,
        val targetDir: File?,
        val treeUriString: String?,
        val displayLabel: String,
        val freeBytes: Long,
        val stagingFreeBytes: Long,
        val isSameVolumeForSaf: Boolean = false,
    ) : ResolvedSaveLocation

    data class Unavailable(
        val type: SaveLocationType,
        val reason: String,
        val fallbackPrimary: Available?,
    ) : ResolvedSaveLocation
}

/**
 * Pure state machine for Option 1 (Staging -> Verify -> Move to SAF -> Done / Error + Retry).
 */
object StagingMoveStateMachine {
    enum class MovePhase {
        DOWNLOADING,
        STAGE_VERIFY,
        MOVING,
        DONE,
        ERROR,
    }

    data class MoveState(
        val phase: MovePhase = MovePhase.DOWNLOADING,
        val progressPct: Int = 0,
        val stagingIntact: Boolean = true,
        val finalUri: String? = null,
        val errorMessage: String? = null,
    )

    sealed interface MoveEvent {
        data object DownloadComplete : MoveEvent
        data object StageVerified : MoveEvent
        data class StageVerifyFailed(val reason: String) : MoveEvent
        data class MoveProgress(val pct: Int) : MoveEvent
        data class MoveSucceeded(val finalUri: String) : MoveEvent
        data class MoveFailed(val reason: String) : MoveEvent
        data object RetryMove : MoveEvent
    }

    fun reduce(state: MoveState, event: MoveEvent): MoveState = when (event) {
        MoveEvent.DownloadComplete -> state.copy(
            phase = MovePhase.STAGE_VERIFY,
            progressPct = 0,
            stagingIntact = true,
            errorMessage = null,
        )
        MoveEvent.StageVerified -> state.copy(
            phase = MovePhase.MOVING,
            progressPct = 0,
            stagingIntact = true,
            errorMessage = null,
        )
        is MoveEvent.StageVerifyFailed -> state.copy(
            phase = MovePhase.ERROR,
            stagingIntact = true,
            errorMessage = event.reason,
        )
        is MoveEvent.MoveProgress -> if (state.phase == MovePhase.MOVING) {
            state.copy(progressPct = event.pct.coerceIn(0, 100))
        } else {
            state
        }
        is MoveEvent.MoveSucceeded -> state.copy(
            phase = MovePhase.DONE,
            progressPct = 100,
            stagingIntact = false,
            finalUri = event.finalUri,
            errorMessage = null,
        )
        is MoveEvent.MoveFailed -> state.copy(
            phase = MovePhase.ERROR,
            stagingIntact = true, // Staging file MUST remain intact so retry can resume move
            errorMessage = event.reason,
        )
        MoveEvent.RetryMove -> if (state.stagingIntact) {
            state.copy(
                phase = MovePhase.STAGE_VERIFY,
                progressPct = 0,
                errorMessage = null,
            )
        } else {
            state.copy(
                phase = MovePhase.ERROR,
                errorMessage = "Staging file missing; please restart download",
            )
        }
    }
}

object StorageVolumeHelper {

    private const val STAGING_ORPHAN_AGE_MS = 24L * 60L * 60L * 1000L

    /**
     * Pure builder for testing volume enumeration cleanly on JVM without Android Context.
     */
    fun buildAppVolumesFromDirs(
        dirs: List<File?>,
        statProvider: (File) -> Pair<Long, Long> = ::readStatFsPair,
    ): List<AppStorageVolume> {
        val result = mutableListOf<AppStorageVolume>()
        val nonNull = dirs.filterNotNull()
        nonNull.forEachIndexed { idx, dir ->
            val (free, total) = runCatching { statProvider(dir) }.getOrDefault(0L to 0L)
            val volType = if (idx == 0) SaveLocationType.APP_PRIMARY else SaveLocationType.APP_SD
            val label = if (idx == 0) "Phone storage" else if (idx == 1) "SD card" else "External storage ${idx}"
            if (idx == 0 || result.none { it.type == SaveLocationType.APP_SD }) {
                result.add(
                    AppStorageVolume(
                        type = volType,
                        label = label,
                        directory = File(dir, "MMH_Downloads"),
                        freeBytes = free,
                        totalBytes = total,
                    )
                )
            }
        }
        return result
    }

    /**
     * Pure resolver so unit tests can assert SD-missing and SAF-revoked behaviors without Context.
     * Never silently falls back to primary; returns [ResolvedSaveLocation.Unavailable] with an explicit fallback handle.
     */
    fun resolveLocationPure(
        preferredType: SaveLocationType,
        treeUriString: String?,
        volumes: List<AppStorageVolume>,
        safChecker: (String) -> SafCheckResult,
    ): ResolvedSaveLocation {
        val primaryVol = volumes.firstOrNull { it.type == SaveLocationType.APP_PRIMARY }
        val primaryAvail = primaryVol?.let {
            ResolvedSaveLocation.Available(
                type = SaveLocationType.APP_PRIMARY,
                stagingDir = it.directory,
                targetDir = it.directory,
                treeUriString = null,
                displayLabel = "Phone storage",
                freeBytes = it.freeBytes,
                stagingFreeBytes = it.freeBytes,
            )
        }

        return when (preferredType) {
            SaveLocationType.APP_PRIMARY -> {
                primaryAvail ?: ResolvedSaveLocation.Unavailable(
                    type = SaveLocationType.APP_PRIMARY,
                    reason = "Save location not available: internal app storage unavailable",
                    fallbackPrimary = null,
                )
            }
            SaveLocationType.APP_SD -> {
                val sdVol = volumes.firstOrNull { it.type == SaveLocationType.APP_SD }
                if (sdVol == null || sdVol.totalBytes <= 0L) {
                    ResolvedSaveLocation.Unavailable(
                        type = SaveLocationType.APP_SD,
                        reason = "Save location not available: choose another",
                        fallbackPrimary = primaryAvail,
                    )
                } else {
                    ResolvedSaveLocation.Available(
                        type = SaveLocationType.APP_SD,
                        stagingDir = sdVol.directory,
                        targetDir = sdVol.directory,
                        treeUriString = null,
                        displayLabel = "SD card",
                        freeBytes = sdVol.freeBytes,
                        stagingFreeBytes = sdVol.freeBytes,
                    )
                }
            }
            SaveLocationType.SAF -> {
                if (treeUriString.isNullOrBlank()) {
                    return ResolvedSaveLocation.Unavailable(
                        type = SaveLocationType.SAF,
                        reason = "Save location not available: no folder selected",
                        fallbackPrimary = primaryAvail,
                    )
                }
                val check = safChecker(treeUriString)
                if (!check.hasPermission || !check.accessible) {
                    return ResolvedSaveLocation.Unavailable(
                        type = SaveLocationType.SAF,
                        reason = check.errorReason ?: "Save location not available: choose another",
                        fallbackPrimary = primaryAvail,
                    )
                }
                // Stage on SD if SAF target is non-primary and SD has space; otherwise pick volume with most free space
                val stagingVol = volumes.maxByOrNull { it.freeBytes } ?: primaryVol
                if (stagingVol == null) {
                    return ResolvedSaveLocation.Unavailable(
                        type = SaveLocationType.SAF,
                        reason = "Save location not available: no staging space",
                        fallbackPrimary = null,
                    )
                }
                val sameVol = check.isPrimaryVolume && stagingVol.type == SaveLocationType.APP_PRIMARY ||
                    (!check.isPrimaryVolume && stagingVol.type == SaveLocationType.APP_SD)
                val targetFree = if (check.freeBytes > 0L) check.freeBytes else stagingVol.freeBytes
                ResolvedSaveLocation.Available(
                    type = SaveLocationType.SAF,
                    stagingDir = stagingVol.directory,
                    targetDir = null,
                    treeUriString = treeUriString,
                    displayLabel = check.folderDisplayName.ifBlank { "Custom folder" },
                    freeBytes = targetFree,
                    stagingFreeBytes = stagingVol.freeBytes,
                    isSameVolumeForSaf = sameVol,
                )
            }
        }
    }

    fun checkFreeSpaceForDownload(
        resolved: ResolvedSaveLocation.Available,
        neededBytes: Long,
    ): String? {
        if (neededBytes <= 0L) return null
        return if (resolved.type == SaveLocationType.SAF) {
            if (resolved.isSameVolumeForSaf) {
                val required = neededBytes * 2L
                if (resolved.freeBytes in 1 until required) {
                    "Not enough space in ${resolved.displayLabel}: need ${DownloadEngine.formatReadableBytes(required)} (for staging + move), free ${DownloadEngine.formatReadableBytes(resolved.freeBytes)}"
                } else null
            } else {
                when {
                    resolved.stagingFreeBytes in 1 until neededBytes ->
                        "Not enough staging space: need ${DownloadEngine.formatReadableBytes(neededBytes)}, free ${DownloadEngine.formatReadableBytes(resolved.stagingFreeBytes)}"
                    resolved.freeBytes in 1 until neededBytes ->
                        "Not enough space in ${resolved.displayLabel}: need ${DownloadEngine.formatReadableBytes(neededBytes)}, free ${DownloadEngine.formatReadableBytes(resolved.freeBytes)}"
                    else -> null
                }
            }
        } else {
            if (resolved.freeBytes in 1 until neededBytes) {
                "Not enough space on ${resolved.displayLabel}: need ${DownloadEngine.formatReadableBytes(neededBytes)}, free ${DownloadEngine.formatReadableBytes(resolved.freeBytes)}"
            } else null
        }
    }

    fun listAvailableAppVolumes(context: Context): List<AppStorageVolume> {
        val rawDirs = ContextCompat.getExternalFilesDirs(context, Environment.DIRECTORY_MOVIES)
            ?.filterNotNull()
            ?: emptyList()
        val fallbackPrimary = if (rawDirs.isEmpty()) listOf(context.filesDir) else rawDirs
        return buildAppVolumesFromDirs(fallbackPrimary)
    }

    fun getAppStorageVolumes(context: Context): List<AppStorageVolume> = listAvailableAppVolumes(context)

    fun resolveCurrentLocation(
        context: Context,
        typeOverride: SaveLocationType? = null,
        treeUriOverride: String? = null,
    ): ResolvedSaveLocation {
        val type = typeOverride ?: SaveLocationType.fromPref(PrefsStore.saveLocationType.value)
        val treeUri = treeUriOverride ?: PrefsStore.saveTreeUri.value
        val volumes = listAvailableAppVolumes(context)
        val res = resolveLocationPure(
            preferredType = type,
            treeUriString = treeUri,
            volumes = volumes,
            safChecker = { uriStr -> inspectSafTreeUri(context, uriStr) },
        )
        when (res) {
            is ResolvedSaveLocation.Available -> {
                runCatching { res.stagingDir.mkdirs() }
                AppLogger.dl(
                    "storage-loc: resolved type=${res.type} label='${res.displayLabel}' " +
                        "free=${DownloadEngine.formatReadableBytes(res.freeBytes)} " +
                        "stagingFree=${DownloadEngine.formatReadableBytes(res.stagingFreeBytes)} " +
                        "stagingDir=${res.stagingDir.absolutePath}",
                )
            }
            is ResolvedSaveLocation.Unavailable -> {
                AppLogger.dlWarn("storage-loc: UNAVAILABLE type=${res.type} reason='${res.reason}'")
            }
        }
        return res
    }

    fun inspectSafTreeUri(context: Context, uri: Uri): SafCheckResult =
        inspectSafTreeUri(context, uri.toString())

    fun inspectSafTreeUri(context: Context, uriString: String): SafCheckResult {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull()
            ?: return SafCheckResult(false, false, 0L, "Invalid folder", false, "Invalid folder URI")

        val hasPersisted = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!hasPersisted) {
            return SafCheckResult(false, false, 0L, extractTreeFolderName(uriString), isTreePrimary(uriString), "Save location not available: permission revoked")
        }

        return try {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, docId)
            val accessible = context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor -> cursor.moveToFirst() } == true

            if (!accessible) {
                return SafCheckResult(true, false, 0L, extractTreeFolderName(uriString), isTreePrimary(uriString), "Save location not available: folder missing or unmounted")
            }

            val freeBytes = readSafFreeBytes(context, docUri)
            SafCheckResult(
                hasPermission = true,
                accessible = true,
                freeBytes = freeBytes,
                folderDisplayName = extractTreeFolderName(uriString),
                isPrimaryVolume = isTreePrimary(uriString),
                errorReason = null,
            )
        } catch (e: Exception) {
            SafCheckResult(
                hasPermission = true,
                accessible = false,
                freeBytes = 0L,
                folderDisplayName = extractTreeFolderName(uriString),
                isPrimaryVolume = isTreePrimary(uriString),
                errorReason = "Save location not available: ${e.message ?: "unaccessible"}",
            )
        }
    }

    private fun readSafFreeBytes(context: Context, docUri: Uri): Long {
        return runCatching {
            val path = runCatching {
                val pfd = context.contentResolver.openFileDescriptor(docUri, "r") ?: return@runCatching null
                pfd.close()
                null
            }.getOrNull()
            // Fallback: evaluate available space on primary staging dir or external files dir
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
            val stat = StatFs(dir.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong
        }.getOrDefault(0L)
    }

    fun extractTreeFolderName(uriString: String?): String {
        if (uriString.isNullOrBlank()) return "Custom folder"
        val decoded = Uri.decode(uriString)
        val afterColon = decoded.substringAfterLast(':', decoded)
        return afterColon.substringAfterLast('/').ifBlank { afterColon }.ifBlank { "Custom folder" }
    }

    fun shortLabel(type: SaveLocationType, treeUriString: String?): String = when (type) {
        SaveLocationType.APP_PRIMARY -> "Phone"
        SaveLocationType.APP_SD -> "SD card"
        SaveLocationType.SAF -> extractTreeFolderName(treeUriString)
    }

    private fun isTreePrimary(uriString: String): Boolean {
        val decoded = Uri.decode(uriString)
        return decoded.contains("primary:", ignoreCase = true)
    }

    private fun readStatFsPair(dir: File): Pair<Long, Long> {
        if (!dir.exists()) dir.mkdirs()
        val stat = StatFs(dir.absolutePath)
        val free = stat.availableBlocksLong * stat.blockSizeLong
        val total = stat.blockCountLong * stat.blockSizeLong
        return free to total
    }

    fun renameStagingFileForContainer(stagingFile: File, container: MediaContainer): File {
        if (!stagingFile.exists() || !container.isPlayableMedia) return stagingFile
        val expectedName = MediaContainerDetector.normalizeFileNameExtension(stagingFile.name, container)
        if (expectedName == stagingFile.name) return stagingFile
        val parent = stagingFile.parentFile ?: return stagingFile
        var candidate = File(parent, expectedName)
        if (candidate.exists() && candidate.absolutePath != stagingFile.absolutePath) {
            val dot = expectedName.lastIndexOf('.')
            val base = if (dot > 0) expectedName.substring(0, dot) else expectedName
            val ext = if (dot > 0) expectedName.substring(dot) else container.extension
            candidate = File(parent, "${base}_${System.currentTimeMillis() % 10_000}$ext")
        }
        return if (stagingFile.renameTo(candidate)) {
            AppLogger.dl("storage-rename: ${stagingFile.name} -> ${candidate.name} (${container.formatLabel})")
            candidate
        } else {
            stagingFile
        }
    }

    /**
     * Option 1 move step: copies completed [stagingFile] into SAF tree [treeUriString] via DocumentsContract,
     * verifies byte count, deletes staging file on success, or retains staging file on error so Retry works.
     */
    fun moveStagingFileToSaf(
        context: Context,
        stagingFile: File,
        treeUriString: String,
        displayFileName: String,
        onProgress: (pct: Int, copiedBytes: Long) -> Unit = { _, _ -> },
    ): Result<Pair<String, String>> {
        if (!stagingFile.exists() || stagingFile.length() <= 0L) {
            return Result.failure(IllegalStateException("Staging file missing: ${stagingFile.name}"))
        }
        val treeUri = runCatching { Uri.parse(treeUriString) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid folder URI"))

        val cr = context.contentResolver
        val treeDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return Result.failure(IllegalStateException("Save location not available"))
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val resolvedMime = MediaContainerDetector.mimeTypeForFileName(displayFileName)

        var createdUri: Uri? = null
        return try {
            createdUri = DocumentsContract.createDocument(cr, parentDocUri, resolvedMime, displayFileName)
                ?: return Result.failure(IllegalStateException("Could not create file in chosen folder (permission denied)"))

            val total = stagingFile.length().coerceAtLeast(1L)
            var copied = 0L
            var lastReportedPct = -1

            AppLogger.dl("storage-move: start staging=${stagingFile.absolutePath} mime=$resolvedMime bytes=$total destName=$displayFileName")
            stagingFile.inputStream().use { input ->
                cr.openOutputStream(createdUri, "w")?.use { output ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        copied += read
                        val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                        if (pct != lastReportedPct && (pct % 5 == 0 || pct == 100)) {
                            lastReportedPct = pct
                            onProgress(pct, copied)
                        }
                    }
                    output.flush()
                } ?: throw IllegalStateException("Cannot open output stream for chosen folder")
            }

            if (copied != stagingFile.length()) {
                throw IllegalStateException("Incomplete move: copied $copied of ${stagingFile.length()} bytes")
            }

            val deleted = stagingFile.delete()
            val finalPathDisplay = "${extractTreeFolderName(treeUriString)}/$displayFileName"
            AppLogger.dl("storage-move: DONE uri=$createdUri finalPath=$finalPathDisplay stagingDeleted=$deleted")
            Result.success(createdUri.toString() to finalPathDisplay)
        } catch (e: Exception) {
            AppLogger.dlError("storage-move: FAILED ${e.message} (keeping staging file intact)", e)
            createdUri?.let { partialUri ->
                runCatching { DocumentsContract.deleteDocument(cr, partialUri) }
            }
            Result.failure(e)
        }
    }

    fun deleteStoredMedia(context: Context, item: DownloadItemEntity) {
        val partFile = File(item.partFilePath)
        val targetFile = File(item.targetFilePath)
        if (partFile.exists()) {
            val ok = runCatching { partFile.delete() }.getOrDefault(false)
            AppLogger.dl("storage-delete: part=${partFile.absolutePath} ok=$ok")
        }
        if (targetFile.exists()) {
            val ok = runCatching { targetFile.delete() }.getOrDefault(false)
            AppLogger.dl("storage-delete: target=${targetFile.absolutePath} ok=$ok")
        }
        if (!item.finalUri.isNullOrBlank()) {
            val uri = runCatching { Uri.parse(item.finalUri) }.getOrNull()
            if (uri != null) {
                val ok = runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
                AppLogger.dl("storage-delete: safUri=${item.finalUri} ok=$ok")
            }
        }
        if (!item.finalPath.isNullOrBlank()) {
            val f = File(item.finalPath)
            if (f.exists() && f.absolutePath != targetFile.absolutePath) {
                runCatching { f.delete() }
            }
        }
    }

    suspend fun cleanupOrphanStagingFiles(context: Context) {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val referenced = runCatching {
            DownloadDatabase.getInstance(appCtx).downloadDao().getAllReferencedFilePaths().toSet()
        }.getOrDefault(emptySet())

        val volumes = listAvailableAppVolumes(appCtx)
        var cleanedCount = 0
        volumes.forEach { vol ->
            val dir = vol.directory
            if (!dir.exists() || !dir.isDirectory) return@forEach
            dir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val abs = file.absolutePath
                val ageMs = now - file.lastModified()
                if (abs !in referenced && ageMs >= STAGING_ORPHAN_AGE_MS && file.name.endsWith(".part", ignoreCase = true)) {
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        cleanedCount++
                        AppLogger.dl("storage-cleanup: deleted orphan staging file $abs (age=${ageMs / 3600_000L}h)")
                    }
                }
            }
        }
        if (cleanedCount > 0) {
            AppLogger.dl("storage-cleanup: total orphans cleaned=$cleanedCount")
        }
    }

    fun persistSafPermission(context: Context, uri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
            AppLogger.dl("storage-loc: persisted SAF permission for ${extractTreeFolderName(uri.toString())}")
            true
        }.onFailure { e ->
            AppLogger.dlError("storage-loc: failed to persist SAF permission: ${e.message}", e)
        }.getOrDefault(false)
    }
}
