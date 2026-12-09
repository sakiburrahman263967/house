package com.sakib.mymoviehouse.download.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query("SELECT * FROM download_items ORDER BY createdAt DESC")
    fun getAllDownloads(): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE status IN ('QUEUED', 'PROBING', 'DOWNLOADING', 'PAUSED', 'MOVING', 'FAILED') ORDER BY createdAt ASC")
    fun getActiveDownloads(): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE status = 'COMPLETED' ORDER BY updatedAt DESC")
    fun getCompletedDownloads(): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE id = :id LIMIT 1")
    suspend fun getDownloadById(id: String): DownloadItemEntity?

    @Query("SELECT * FROM download_items WHERE status = 'QUEUED' ORDER BY createdAt ASC LIMIT 1")
    suspend fun getNextQueuedDownload(): DownloadItemEntity?

    @Query("SELECT COUNT(*) FROM download_items WHERE status IN ('QUEUED', 'PROBING', 'DOWNLOADING', 'MOVING')")
    suspend fun countPendingQueueItems(): Int

    @Query("SELECT targetFilePath FROM download_items WHERE status IN ('QUEUED', 'PROBING', 'DOWNLOADING', 'PAUSED', 'MOVING', 'COMPLETED')")
    suspend fun getKnownTargetPaths(): List<String>

    @Query("SELECT partFilePath FROM download_items UNION SELECT targetFilePath FROM download_items")
    suspend fun getAllReferencedFilePaths(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateDownload(item: DownloadItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownloads(items: List<DownloadItemEntity>)

    @Update
    suspend fun updateDownload(item: DownloadItemEntity)

    @Query("UPDATE download_items SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: DownloadStatus, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE download_items SET status = 'FAILED', errorMessage = :errorMessage, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateFailed(id: String, errorMessage: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE download_items SET status = 'FAILED', errorMessage = :errorMessage, containerFormat = :containerFormat, mediaValidated = 0, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateFailedWithKind(
        id: String,
        errorMessage: String,
        containerFormat: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("UPDATE download_items SET streamUrl = :streamUrl, errorMessage = NULL, status = 'QUEUED', updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateRetrySource(
        id: String,
        streamUrl: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("UPDATE download_items SET errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id")
    suspend fun clearError(id: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE download_items SET status = 'QUEUED', updatedAt = :updatedAt WHERE status IN ('PROBING', 'DOWNLOADING', 'MOVING')")
    suspend fun requeueInterruptedDownloads(updatedAt: Long = System.currentTimeMillis())

    @Query(
        "UPDATE download_items SET totalBytes = :totalBytes, acceptRanges = :acceptRanges, " +
            "etag = :etag, lastModified = :lastModified, streamUrl = :streamUrl, " +
            "updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateProbeMetadata(
        id: String,
        totalBytes: Long,
        acceptRanges: Boolean,
        etag: String?,
        lastModified: String?,
        streamUrl: String,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("UPDATE download_items SET downloadedBytes = :downloaded, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateProgress(id: String, downloaded: Long, updatedAt: Long = System.currentTimeMillis())

    @Query(
        "UPDATE download_items SET status = :status, finalUri = :finalUri, finalPath = :finalPath, " +
            "downloadedBytes = :downloadedBytes, updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateFinalMoveResult(
        id: String,
        status: DownloadStatus,
        finalUri: String?,
        finalPath: String?,
        downloadedBytes: Long,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query(
        "UPDATE download_items SET targetFilePath = :targetFilePath, " +
            "containerFormat = :containerFormat, videoCodec = :videoCodec, " +
            "audioCodec = :audioCodec, resolutionLabel = :resolutionLabel, " +
            "mediaDurationMs = :mediaDurationMs, mediaValidated = :mediaValidated, " +
            "updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateMediaMetadata(
        id: String,
        targetFilePath: String,
        containerFormat: String,
        videoCodec: String?,
        audioCodec: String?,
        resolutionLabel: String?,
        mediaDurationMs: Long,
        mediaValidated: Boolean,
        updatedAt: Long = System.currentTimeMillis(),
    )

    @Query("DELETE FROM download_items WHERE id = :id")
    suspend fun deleteDownload(id: String)

    // Segment operations
    @Query("SELECT * FROM download_segments WHERE downloadId = :downloadId ORDER BY segmentIndex ASC")
    suspend fun getSegmentsForDownload(downloadId: String): List<DownloadSegmentEntity>

    @Query("SELECT * FROM download_segments WHERE downloadId = :downloadId ORDER BY segmentIndex ASC")
    fun observeSegmentsForDownload(downloadId: String): Flow<List<DownloadSegmentEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegments(segments: List<DownloadSegmentEntity>)

    @Query("UPDATE download_segments SET currentDownloadedBytes = :downloaded, isCompleted = :completed WHERE segmentId = :segmentId")
    suspend fun updateSegmentProgress(segmentId: Long, downloaded: Long, completed: Boolean)

    @Query("DELETE FROM download_segments WHERE downloadId = :downloadId")
    suspend fun deleteSegmentsForDownload(downloadId: String)

    @Transaction
    suspend fun replaceSegments(downloadId: String, segments: List<DownloadSegmentEntity>) {
        deleteSegmentsForDownload(downloadId)
        insertSegments(segments)
    }
}
