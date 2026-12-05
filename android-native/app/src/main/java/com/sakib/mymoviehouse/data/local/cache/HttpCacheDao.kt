package com.sakib.mymoviehouse.data.local.cache

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

data class CacheKindStatsTuple(
    val kind: String,
    val entryCount: Int,
    val totalBytes: Long,
)

data class HttpCacheEvictRow(
    val key: String,
    val sizeBytes: Long,
)

@Dao
interface HttpCacheDao {

    @Query("SELECT * FROM http_cache WHERE `key` = :key LIMIT 1")
    suspend fun getByKey(key: String): HttpCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: HttpCacheEntity)

    @Query("UPDATE http_cache SET lastAccessedAt = :accessedAt WHERE `key` = :key")
    suspend fun touch(key: String, accessedAt: Long)

    @Query("UPDATE http_cache SET fetchedAt = :fetchedAt, expiresAt = :expiresAt, staleUntil = :staleUntil, lastAccessedAt = :fetchedAt WHERE `key` = :key")
    suspend fun refreshTtl(key: String, fetchedAt: Long, expiresAt: Long, staleUntil: Long)

    @Query("DELETE FROM http_cache WHERE `key` = :key")
    suspend fun deleteByKey(key: String)

    @Query("DELETE FROM http_cache WHERE kind = :kind")
    suspend fun deleteByKind(kind: String)

    @Query("DELETE FROM http_cache WHERE addonId = :addonId")
    suspend fun deleteByAddonId(addonId: String)

    @Query("DELETE FROM http_cache")
    suspend fun clearAll()

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM http_cache")
    suspend fun totalSizeBytes(): Long

    @Query("SELECT COUNT(*) FROM http_cache")
    suspend fun totalCount(): Int

    @Query("SELECT kind, COUNT(*) AS entryCount, COALESCE(SUM(sizeBytes), 0) AS totalBytes FROM http_cache GROUP BY kind")
    suspend fun statsByKind(): List<CacheKindStatsTuple>

    @Query("SELECT `key`, sizeBytes FROM http_cache ORDER BY lastAccessedAt ASC, fetchedAt ASC LIMIT :limit")
    suspend fun oldestEntries(limit: Int): List<HttpCacheEvictRow>

    @Query("DELETE FROM http_cache WHERE `key` IN (:keys)")
    suspend fun deleteKeys(keys: List<String>)
}
