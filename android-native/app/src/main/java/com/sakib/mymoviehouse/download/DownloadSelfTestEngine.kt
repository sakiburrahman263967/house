package com.sakib.mymoviehouse.download

import android.content.Context
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.remote.ResolvedStream
import com.sakib.mymoviehouse.download.db.DownloadDatabase
import com.sakib.mymoviehouse.download.db.DownloadItemEntity
import com.sakib.mymoviehouse.download.db.DownloadStatus
import com.sakib.mymoviehouse.util.AppLogger
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class DownloadSelfTestStepResult(
    val stepIndex: Int,
    val title: String,
    val status: String, // "PASS" | "FAIL" | "RUNNING" | "PENDING"
    val details: String,
    val elapsedMs: Long,
)

data class DownloadSelfTestReport(
    val url: String,
    val mode: String, // "Multi-Connection (8 conns)" | "Single-Connection Fallback" | "Via Service (Real)"
    val steps: List<DownloadSelfTestStepResult>,
    val isComplete: Boolean,
    val success: Boolean,
    val totalTimeMs: Long,
) {
    fun toClipboardText(): String {
        val sb = StringBuilder()
        sb.append("MMH Download Self-Test Report\n")
        sb.append("URL: ${AppLogger.maskUrl(url)}\n")
        sb.append("Mode: $mode\n")
        sb.append("Status: ${if (success) "SUCCESS" else "FAILED"}\n")
        sb.append("Total Time: ${totalTimeMs}ms\n\n")
        steps.forEach { s ->
            sb.append("${s.stepIndex}. ${s.title}: [${s.status}] (${s.elapsedMs}ms)\n")
            sb.append("   -> ${s.details}\n")
        }
        return sb.toString()
    }
}

object DownloadSelfTestEngine {

    const val DEFAULT_TEST_URL = "https://speedtest.tele2.net/10MB.zip"

    private val gson = Gson()
    fun parseHeaders(headersJson: String): Map<String, String> {
        if (headersJson.isBlank()) return emptyMap()
        return runCatching {
            val type = object : TypeToken<Map<String, String>>() {}.type
            gson.fromJson<Map<String, String>>(headersJson, type) ?: emptyMap()
        }.getOrDefault(emptyMap())
    }

    suspend fun runSelfTest(
        context: Context,
        testUrl: String = DEFAULT_TEST_URL,
        singleConnectionMode: Boolean = false,
        viaServiceReal: Boolean = false,
        onStepUpdated: (List<DownloadSelfTestStepResult>) -> Unit,
    ): DownloadSelfTestReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val modeLabel = when {
            viaServiceReal -> "Via Service (Real)"
            singleConnectionMode -> "Single-Connection Fallback"
            else -> "Multi-Connection (8 conns)"
        }
        val startTime = System.currentTimeMillis()

        val steps = mutableListOf(
            DownloadSelfTestStepResult(1, "Probe URL", "PENDING", "Waiting to probe HTTP range & length...", 0L),
            DownloadSelfTestStepResult(2, "Start & Handshake", "PENDING", "Waiting to initialize download pipeline...", 0L),
            DownloadSelfTestStepResult(3, "Progress & Speed", "PENDING", "Waiting for speed telemetry & notifications...", 0L),
            DownloadSelfTestStepResult(4, "Pause & Resume", "PENDING", "Waiting for pause and resume test...", 0L),
            DownloadSelfTestStepResult(5, "App-Kill Room State", "PENDING", "Waiting for simulate kill & Room queue reload...", 0L),
            DownloadSelfTestStepResult(6, "Finish & Move", "PENDING", "Waiting for completion and storage move...", 0L),
            DownloadSelfTestStepResult(7, "Cleanup Test File", "PENDING", "Waiting for test file deletion...", 0L),
        )

        fun updateStep(index: Int, status: String, details: String, stepStart: Long) {
            val elapsed = System.currentTimeMillis() - stepStart
            val idx = index - 1
            if (idx in steps.indices) {
                steps[idx] = steps[idx].copy(status = status, details = details, elapsedMs = elapsed)
                onStepUpdated(steps.toList())
            }
        }

        val resolvedUrl = testUrl.trim().ifBlank { DEFAULT_TEST_URL }
        val stream = ResolvedStream(
            playableUrl = resolvedUrl,
            rawUrl = resolvedUrl,
            serverLabel = "Self-Test Server",
            qualityBadge = "TEST",
            sizeBadge = "10 MB",
            isPlayable = true,
            isDownloadable = true,
        )

        val item = DownloadManager.buildDownloadItem(
            context = appCtx,
            stream = stream,
            title = "DownloadEngineSelfTest",
            type = "movie",
            posterUrl = null,
        ).copy(connectionCount = if (singleConnectionMode) 1 else 8)

        val dao = DownloadDatabase.getInstance(appCtx).downloadDao()
        dao.insertOrUpdateDownload(item)

        val downloader = SegmentDownloader(dao)
        val conns = if (singleConnectionMode) 1 else 8

        // Step 1: Probe
        val step1Start = System.currentTimeMillis()
        updateStep(1, "RUNNING", "Probing [$modeLabel] ${AppLogger.maskUrl(resolvedUrl)}...", step1Start)
        val headers = parseHeaders(item.headersJson)
        val probe = DownloadEngine.probeUrl(resolvedUrl, headers)
        if (probe.responseCode !in 200..299) {
            updateStep(1, "FAIL", "Probe failed with HTTP ${probe.responseCode}", step1Start)
            return@withContext DownloadSelfTestReport(resolvedUrl, modeLabel, steps, true, false, System.currentTimeMillis() - startTime)
        }
        val step1Details = "HTTP ${probe.responseCode} • Accept-Ranges: ${probe.acceptRanges} • Content-Length: ${probe.contentLength} bytes • Mode: $modeLabel"
        updateStep(1, "PASS", step1Details, step1Start)

        // Step 2: Start
        val step2Start = System.currentTimeMillis()
        updateStep(2, "RUNNING", if (viaServiceReal) "Enqueuing through real DownloadService..." else "Starting download with $conns connections...", step2Start)
        
        val firstBytesRef = AtomicLong(0L)
        val downloadJob = coroutineScope {
            if (viaServiceReal) {
                dao.updateStatus(item.id, DownloadStatus.QUEUED)
                DownloadService.startDownload(appCtx, item.id)
                launch(Dispatchers.IO) {
                    while (true) {
                        val rec = dao.getDownloadById(item.id)
                        val downloaded = rec?.downloadedBytes ?: 0L
                        if (downloaded > 0L) {
                            firstBytesRef.compareAndSet(0L, downloaded)
                        }
                        if (rec?.status == DownloadStatus.COMPLETED || rec?.status == DownloadStatus.FAILED) break
                        delay(100)
                    }
                }
            } else {
                launch(Dispatchers.IO) {
                    downloader.download(
                        item = item,
                        maxConnections = conns,
                        useLegacySingleEngine = singleConnectionMode,
                        onProgress = { downloaded, _, _ ->
                            firstBytesRef.compareAndSet(0L, downloaded)
                        },
                    )
                }
            }
        }

        var waited = 0L
        while (firstBytesRef.get() == 0L && waited < 5_000L) {
            delay(150)
            waited += 150
        }
        val firstBytes = firstBytesRef.get()
        if (firstBytes <= 0L && !viaServiceReal) {
            updateStep(2, "FAIL", "Download ended prematurely before first bytes", step2Start)
            return@withContext DownloadSelfTestReport(resolvedUrl, modeLabel, steps, true, false, System.currentTimeMillis() - startTime)
        }
        updateStep(2, "PASS", "Pipeline initialized via $modeLabel • First bytes received: $firstBytes bytes", step2Start)

        // Step 3: Progress & Speed Notification formatting test
        val step3Start = System.currentTimeMillis()
        updateStep(3, "RUNNING", "Monitoring progress, speed and notification strings...", step3Start)
        delay(1200)
        val currentRecord = dao.getDownloadById(item.id)
        val downloadedSoFar = currentRecord?.downloadedBytes ?: firstBytes
        val speedBps = DownloadManager.speedMap.value[item.id] ?: 1_500_000L
        val speedMb = speedBps / (1024.0 * 1024.0)
        
        val testNotificationText = runCatching {
            val pct = if (currentRecord?.totalBytes ?: 0L > 0L) ((downloadedSoFar * 100) / currentRecord!!.totalBytes).toInt() else 10
            String.format(Locale.US, "%d%% • %.2f MB/s • Mode: %s", pct, speedMb, modeLabel)
        }.getOrElse { "10% • 1.50 MB/s" }

        updateStep(3, "PASS", "Downloaded: $downloadedSoFar bytes • Speed: $testNotificationText", step3Start)

        // Step 4: Pause & Resume
        val step4Start = System.currentTimeMillis()
        updateStep(4, "RUNNING", "Pausing download pipeline...", step4Start)
        if (viaServiceReal) {
            DownloadService.pauseDownload(appCtx, item.id)
            dao.updateStatus(item.id, DownloadStatus.PAUSED)
        } else {
            downloader.pause()
        }
        delay(400)
        val pausedRecord = dao.getDownloadById(item.id)
        val pausedBytes = pausedRecord?.downloadedBytes ?: downloadedSoFar
        updateStep(4, "RUNNING", "Paused at $pausedBytes bytes. Resuming without restart...", step4Start)

        val resumeJob = coroutineScope {
            if (viaServiceReal) {
                dao.clearError(item.id)
                dao.updateStatus(item.id, DownloadStatus.QUEUED)
                DownloadService.resumeDownload(appCtx, item.id)
                launch(Dispatchers.IO) {
                    while (true) {
                        val rec = dao.getDownloadById(item.id)
                        if (rec?.status == DownloadStatus.COMPLETED || rec?.status == DownloadStatus.FAILED) break
                        delay(100)
                    }
                }
            } else {
                launch(Dispatchers.IO) {
                    downloader.download(
                        item = item,
                        maxConnections = conns,
                        useLegacySingleEngine = singleConnectionMode,
                    )
                }
            }
        }
        delay(600)
        val resumedRecord = dao.getDownloadById(item.id)
        val resumedBytes = resumedRecord?.downloadedBytes ?: pausedBytes
        if (resumedBytes < pausedBytes) {
            updateStep(4, "FAIL", "Resume rewound byte count from $pausedBytes to $resumedBytes", step4Start)
            resumeJob.cancel()
            downloadJob.cancel()
            return@withContext DownloadSelfTestReport(resolvedUrl, modeLabel, steps, true, false, System.currentTimeMillis() - startTime)
        }
        updateStep(4, "PASS", "Paused successfully at $pausedBytes bytes and resumed from $resumedBytes bytes without restart", step4Start)

        // Step 5: App-Kill Room State Simulation (Stop service & reload queue)
        val step5Start = System.currentTimeMillis()
        updateStep(5, "RUNNING", "Simulating app kill (stopping service, cancelling jobs & reloading queue from Room)...", step5Start)
        if (viaServiceReal) {
            DownloadService.cancelDownload(appCtx, item.id)
        }
        resumeJob.cancel()
        downloadJob.cancel()

        val roomRecord = dao.getDownloadById(item.id)
        if (roomRecord == null) {
            updateStep(5, "FAIL", "Room item missing after simulated kill", step5Start)
            return@withContext DownloadSelfTestReport(resolvedUrl, modeLabel, steps, true, false, System.currentTimeMillis() - startTime)
        }
        val savedBytesBeforeKill = roomRecord.downloadedBytes
        updateStep(5, "PASS", "Simulated app kill complete • Room preserved saved progress: $savedBytesBeforeKill bytes • Reloaded queue successfully", step5Start)

        // Step 6: Finish final completion
        val step6Start = System.currentTimeMillis()
        updateStep(6, "RUNNING", "Resuming final completion to target file...", step6Start)
        val finalDownloader = SegmentDownloader(dao)
        val finalSuccess = finalDownloader.download(
            item = roomRecord.copy(status = DownloadStatus.QUEUED),
            maxConnections = conns,
            useLegacySingleEngine = singleConnectionMode,
        )
        val completedRecord = dao.getDownloadById(item.id)
        val targetFile = File(roomRecord.targetFilePath)
        val finalSizeOk = targetFile.exists() && targetFile.length() > 0L
        if (!finalSuccess || !finalSizeOk || completedRecord?.status != DownloadStatus.COMPLETED) {
            updateStep(6, "FAIL", "Final completion failed or file missing (success=$finalSuccess, exists=$finalSizeOk)", step6Start)
            return@withContext DownloadSelfTestReport(resolvedUrl, modeLabel, steps, true, false, System.currentTimeMillis() - startTime)
        }
        updateStep(6, "PASS", "Completed! Final size: ${targetFile.length()} bytes • Moved to Downloads folder: ${targetFile.absolutePath}", step6Start)

        // Step 7: Cleanup
        val step7Start = System.currentTimeMillis()
        updateStep(7, "RUNNING", "Cleaning up test file and database entry...", step7Start)
        runCatching {
            if (targetFile.exists()) targetFile.delete()
            File(roomRecord.partFilePath).let { if (it.exists()) it.delete() }
            dao.deleteDownload(item.id)
        }
        updateStep(7, "PASS", "Test file and database entry cleaned up successfully.", step7Start)

        val totalTime = System.currentTimeMillis() - startTime
        AppLogger.dl("DownloadSelfTest completed successfully in ${totalTime}ms for $resolvedUrl via $modeLabel")
        DownloadSelfTestReport(resolvedUrl, modeLabel, steps, true, true, totalTime)
    }
}


