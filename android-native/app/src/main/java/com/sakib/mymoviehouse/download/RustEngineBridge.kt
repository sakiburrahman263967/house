package com.sakib.mymoviehouse.download

data class RustSegmentSpec(
    val segmentIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long,
    val isCompleted: Boolean,
)

data class RustJobSpec(
    val id: String,
    val url: String,
    val headers: Map<String, String>,
    val destPath: String,
    val partPath: String,
    val connections: Int,
    val speedLimitKbps: Long,
    val retryCount: Int,
    val stallTimeoutSec: Int,
    val savedSegments: List<RustSegmentSpec>,
    val etag: String?,
    val lastModified: String?,
    val totalBytes: Long?,
    val perHostCap: Int,
    val useLegacySingleEngine: Boolean,
)

data class RustProbeInfo(
    val contentLength: Long?,
    val acceptRanges: Boolean,
    val etag: String?,
    val lastModified: String?,
    val contentType: String?,
    val resolvedHost: String,
    val finalUrl: String?,
    val responseCode: Int,
)

interface RustListener {
    fun onProbe(info: RustProbeInfo)
    fun onProgress(
        downloadedBytes: Long,
        totalBytes: Long?,
        speedBps: Long,
        segments: List<RustSegmentSpec>,
    )
    fun onNeedNewUrl(reason: String): String?
    fun onError(code: String, message: String)
    fun onDone(path: String)
}

/**
 * Bridge over the UniFFI-generated Kotlin bindings so the app compiles both
 * with `-PrustEnabled=true` (real Rust `.so`) and `-PrustEnabled=false`
 * (local Android Studio without Rust toolchain), and so unit tests can mock it.
 */
interface RustEngineBridge {
    fun isAvailable(): Boolean
    fun engineVersion(): String
    fun start(job: RustJobSpec, listener: RustListener)
    fun resume(job: RustJobSpec, listener: RustListener)
    fun pause(id: String): Boolean
    fun cancel(id: String): Boolean
}
