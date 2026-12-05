package com.sakib.mymoviehouse.data.local.cache

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persistent HTTP/API response cache row (`http_cache`).
 * `key` is strictly a SHA-256 hex digest of the canonical request key — never a plaintext URL or token.
 */
@Entity(
    tableName = "http_cache",
    indices = [
        Index(value = ["kind"]),
        Index(value = ["lastAccessedAt"]),
        Index(value = ["fetchedAt"]),
    ],
)
data class HttpCacheEntity(
    @PrimaryKey
    @ColumnInfo(name = "key")
    val key: String,
    @ColumnInfo(name = "body")
    val body: String,
    @ColumnInfo(name = "fetchedAt")
    val fetchedAt: Long,
    @ColumnInfo(name = "expiresAt")
    val expiresAt: Long,
    @ColumnInfo(name = "staleUntil")
    val staleUntil: Long,
    @ColumnInfo(name = "etag")
    val etag: String? = null,
    @ColumnInfo(name = "kind")
    val kind: String = CacheKind.OTHER.name,
    @ColumnInfo(name = "addonId")
    val addonId: String? = null,
    @ColumnInfo(name = "lastAccessedAt")
    val lastAccessedAt: Long = fetchedAt,
    @ColumnInfo(name = "sizeBytes")
    val sizeBytes: Long = body.toByteArray(Charsets.UTF_8).size.toLong(),
)
