package com.sakib.mymoviehouse.data.local.cache

/**
 * Cache category stored in Room `http_cache` and reported under Developer -> Cache stats.
 */
enum class CacheKind {
    CATALOG,
    META,
    STREAMS,
    SUBTITLES,
    OTHER,
}

enum class CacheFetchStatus {
    HIT_FRESH,
    HIT_STALE,
    MISS,
    REFRESH,
    OFFLINE_STALE,
    FAIL,
}
