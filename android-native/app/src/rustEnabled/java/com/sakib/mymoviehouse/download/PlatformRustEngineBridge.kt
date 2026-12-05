package com.sakib.mymoviehouse.download

import uniffi.mmh_downloader.DownloadException
import uniffi.mmh_downloader.DownloadListener
import uniffi.mmh_downloader.JobSpec
import uniffi.mmh_downloader.ProbeInfo
import uniffi.mmh_downloader.SegmentSpec

object PlatformRustEngineBridge : RustEngineBridge {

    override fun isAvailable(): Boolean = runCatching {
        uniffi.mmh_downloader.engineVersion().isNotBlank()
    }.getOrDefault(false)

    override fun engineVersion(): String = runCatching {
        uniffi.mmh_downloader.engineVersion()
    }.getOrElse { "unavailable" }

    override fun start(job: RustJobSpec, listener: RustListener) {
        try {
            uniffi.mmh_downloader.start(job.toUniffi(), listener.toUniffi())
        } catch (e: DownloadException) {
            listener.onError("INTERNAL", e.localizedMessage ?: "Rust start error")
        } catch (t: Throwable) {
            listener.onError("INTERNAL", t.localizedMessage ?: t.javaClass.simpleName)
        }
    }

    override fun resume(job: RustJobSpec, listener: RustListener) {
        try {
            uniffi.mmh_downloader.resume(job.toUniffi(), listener.toUniffi())
        } catch (e: DownloadException) {
            listener.onError("INTERNAL", e.localizedMessage ?: "Rust resume error")
        } catch (t: Throwable) {
            listener.onError("INTERNAL", t.localizedMessage ?: t.javaClass.simpleName)
        }
    }

    override fun pause(id: String): Boolean = runCatching {
        uniffi.mmh_downloader.pause(id)
    }.getOrDefault(false)

    override fun cancel(id: String): Boolean = runCatching {
        uniffi.mmh_downloader.cancel(id)
    }.getOrDefault(false)

    private fun RustJobSpec.toUniffi(): JobSpec = JobSpec(
        id = id,
        url = url,
        headers = headers,
        destPath = destPath,
        partPath = partPath,
        connections = connections.coerceAtLeast(1).toUInt(),
        speedLimitKbps = speedLimitKbps.coerceAtLeast(0L).toULong(),
        retryCount = retryCount.coerceAtLeast(1).toUInt(),
        stallTimeoutSec = stallTimeoutSec.coerceAtLeast(2).toUInt(),
        savedSegments = savedSegments.map {
            SegmentSpec(
                segmentIndex = it.segmentIndex.coerceAtLeast(0).toUInt(),
                startByte = it.startByte.coerceAtLeast(0L).toULong(),
                endByte = it.endByte.coerceAtLeast(0L).toULong(),
                downloadedBytes = it.downloadedBytes.coerceAtLeast(0L).toULong(),
                isCompleted = it.isCompleted,
            )
        },
        etag = etag,
        lastModified = lastModified,
        totalBytes = totalBytes?.takeIf { it > 0L }?.toULong(),
        perHostCap = perHostCap.coerceAtLeast(1).toUInt(),
        useLegacySingleEngine = useLegacySingleEngine,
    )

    private fun RustListener.toUniffi(): DownloadListener = object : DownloadListener {
        override fun onProbe(info: ProbeInfo) {
            this@toUniffi.onProbe(
                RustProbeInfo(
                    contentLength = info.contentLength?.toLong(),
                    acceptRanges = info.acceptRanges,
                    etag = info.etag,
                    lastModified = info.lastModified,
                    contentType = info.contentType,
                    resolvedHost = info.resolvedHost,
                    finalUrl = info.finalUrl,
                    responseCode = info.responseCode.toInt(),
                )
            )
        }

        override fun onProgress(
            downloadedBytes: ULong,
            totalBytes: ULong?,
            speedBps: ULong,
            segments: List<SegmentSpec>,
        ) {
            this@toUniffi.onProgress(
                downloadedBytes = downloadedBytes.toLong(),
                totalBytes = totalBytes?.toLong(),
                speedBps = speedBps.toLong(),
                segments = segments.map {
                    RustSegmentSpec(
                        segmentIndex = it.segmentIndex.toInt(),
                        startByte = it.startByte.toLong(),
                        endByte = it.endByte.toLong(),
                        downloadedBytes = it.downloadedBytes.toLong(),
                        isCompleted = it.isCompleted,
                    )
                },
            )
        }

        override fun onNeedNewUrl(reason: String): String? {
            return this@toUniffi.onNeedNewUrl(reason)
        }

        override fun onError(code: String, message: String) {
            this@toUniffi.onError(code, message)
        }

        override fun onDone(path: String) {
            this@toUniffi.onDone(path)
        }
    }
}
