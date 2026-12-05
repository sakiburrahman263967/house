package com.sakib.mymoviehouse.data.local.cache

import java.util.concurrent.ConcurrentHashMap

/**
 * Storage backend contract for persistent HTTP/API cache (`http_cache`).
 * Production uses [RoomHttpCacheBackend]; unit tests use [InMemoryHttpCacheBackend].
 */
interface HttpCacheBackend {
    suspend fun getByKey(key: String): HttpCacheEntity?
    suspend fun upsert(entity: HttpCacheEntity)
    suspend fun touch(key: String, accessedAt: Long)
    suspend fun refreshTtl(key: String, fetchedAt: Long, expiresAt: Long, staleUntil: Long)
    suspend fun deleteByKey(key: String)
    suspend fun deleteByKind(kind: CacheKind)
    suspend fun deleteByAddonId(addonId: String)
    suspend fun clearAll()
    suspend fun totalSizeBytes(): Long
    suspend fun totalCount(): Int
    suspend fun statsByKind(): List<CacheKindStatsTuple>
    suspend fun oldestEntries(limit: Int): List<HttpCacheEvictRow>
    suspend fun deleteKeys(keys: List<String>)
}

class RoomHttpCacheBackend(private val dao: HttpCacheDao) : HttpCacheBackend {
    override suspend fun getByKey(key: String): HttpCacheEntity? = dao.getByKey(key)
    override suspend fun upsert(entity: HttpCacheEntity) = dao.upsert(entity)
    override suspend fun touch(key: String, accessedAt: Long) = dao.touch(key, accessedAt)
    override suspend fun refreshTtl(key: String, fetchedAt: Long, expiresAt: Long, staleUntil: Long) =
        dao.refreshTtl(key, fetchedAt, expiresAt, staleUntil)
    override suspend fun deleteByKey(key: String) = dao.deleteByKey(key)
    override suspend fun deleteByKind(kind: CacheKind) = dao.deleteByKind(kind.name)
    override suspend fun deleteByAddonId(addonId: String) = dao.deleteByAddonId(addonId)
    override suspend fun clearAll() = dao.clearAll()
    override suspend fun totalSizeBytes(): Long = dao.totalSizeBytes()
    override suspend fun totalCount(): Int = dao.totalCount()
    override suspend fun statsByKind(): List<CacheKindStatsTuple> = dao.statsByKind()
    override suspend fun oldestEntries(limit: Int): List<HttpCacheEvictRow> = dao.oldestEntries(limit)
    override suspend fun deleteKeys(keys: List<String>) {
        if (keys.isNotEmpty()) dao.deleteKeys(keys)
    }
}

class InMemoryHttpCacheBackend : HttpCacheBackend {
    private val map = ConcurrentHashMap<String, HttpCacheEntity>()

    override suspend fun getByKey(key: String): HttpCacheEntity? = map[key]

    override suspend fun upsert(entity: HttpCacheEntity) {
        map[entity.key] = entity
    }

    override suspend fun touch(key: String, accessedAt: Long) {
        map[key]?.let { map[key] = it.copy(lastAccessedAt = accessedAt) }
    }

    override suspend fun refreshTtl(key: String, fetchedAt: Long, expiresAt: Long, staleUntil: Long) {
        map[key]?.let {
            map[key] = it.copy(
                fetchedAt = fetchedAt,
                expiresAt = expiresAt,
                staleUntil = staleUntil,
                lastAccessedAt = fetchedAt,
            )
        }
    }

    override suspend fun deleteByKey(key: String) {
        map.remove(key)
    }

    override suspend fun deleteByKind(kind: CacheKind) {
        map.entries.removeIf { it.value.kind == kind.name }
    }

    override suspend fun deleteByAddonId(addonId: String) {
        map.entries.removeIf { it.value.addonId == addonId }
    }

    override suspend fun clearAll() {
        map.clear()
    }

    override suspend fun totalSizeBytes(): Long = map.values.sumOf { it.sizeBytes }

    override suspend fun totalCount(): Int = map.size

    override suspend fun statsByKind(): List<CacheKindStatsTuple> {
        return map.values.groupBy { it.kind }.map { (k, items) ->
            CacheKindStatsTuple(
                kind = k,
                entryCount = items.size,
                totalBytes = items.sumOf { it.sizeBytes },
            )
        }
    }

    override suspend fun oldestEntries(limit: Int): List<HttpCacheEvictRow> {
        return map.values
            .sortedWith(compareBy<HttpCacheEntity> { it.lastAccessedAt }.thenBy { it.fetchedAt })
            .take(limit)
            .map { HttpCacheEvictRow(it.key, it.sizeBytes) }
    }

    override suspend fun deleteKeys(keys: List<String>) {
        keys.forEach { map.remove(it) }
    }
}
