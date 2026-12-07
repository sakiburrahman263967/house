package com.sakib.mymoviehouse.download.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class DownloadStatus {
    QUEUED,
    PROBING,
    DOWNLOADING,
    PAUSED,
    MOVING,
    COMPLETED,
    FAILED,
}

@Entity(tableName = "download_items")
data class DownloadItemEntity(
    @PrimaryKey val id: String, // e.g. mediaId or uuid
    val title: String,
    val type: String, // "movie" or "series"
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeLabel: String? = null,
    val posterUrl: String? = null,
    val streamUrl: String,
    val originalUrl: String,
    val quality: String,
    val language: String,
    val headersJson: String = "",
    val targetFilePath: String,
    val partFilePath: String,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val acceptRanges: Boolean = true,
    val etag: String? = null,
    val lastModified: String? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val retryCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val sourceName: String = "",
    val hostName: String = "",
    val connectionCount: Int = 8,
    val saveLocationType: String = "APP_PRIMARY",
    val saveTreeUri: String? = null,
    val finalUri: String? = null,
    val finalPath: String? = null,
    val containerFormat: String = "",
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val resolutionLabel: String? = null,
    val mediaDurationMs: Long = 0L,
    val mediaValidated: Boolean = false,
)

@Entity(
    tableName = "download_segments",
    foreignKeys = [
        ForeignKey(
            entity = DownloadItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["downloadId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index(value = ["downloadId"])]
)
data class DownloadSegmentEntity(
    @PrimaryKey(autoGenerate = true) val segmentId: Long = 0L,
    val downloadId: String,
    val segmentIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val currentDownloadedBytes: Long,
    val isCompleted: Boolean = false,
)
