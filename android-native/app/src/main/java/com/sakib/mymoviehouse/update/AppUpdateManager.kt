package com.sakib.mymoviehouse.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.sakib.mymoviehouse.data.local.PrefsStore
import com.sakib.mymoviehouse.data.remote.HttpClients
import com.sakib.mymoviehouse.startup.AppStartupCoordinator
import com.sakib.mymoviehouse.util.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class Available(
        val release: ReleaseInfo,
        val asset: ReleaseAsset,
    ) : UpdateUiState
    data class Downloading(
        val release: ReleaseInfo,
        val asset: ReleaseAsset,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progressPercent: Int,
    ) : UpdateUiState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val asset: ReleaseAsset,
        val apkFile: File,
    ) : UpdateUiState
    data class NeedsInstallPermission(
        val release: ReleaseInfo,
        val asset: ReleaseAsset,
        val apkFile: File,
    ) : UpdateUiState
    data class Error(
        val release: ReleaseInfo,
        val asset: ReleaseAsset,
        val message: String,
    ) : UpdateUiState
}

/**
 * Coordinates non-blocking GitHub Release update checks, APK downloads with progress
 * and byte-size verification, and FileProvider installation.
 *
 * Never wipes user data (SharedPreferences, downloads, Room DB, history).
 */
object AppUpdateManager {

    private const val TAG = "UPDATE"
    private const val UPDATES_SUBDIR = "updates"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val autoCheckAttemptedThisProcess = AtomicBoolean(false)

    @Volatile
    private var dismissedTagThisSession: String? = null

    @Volatile
    private var checkJob: Job? = null

    @Volatile
    private var downloadJob: Job? = null

    @Volatile
    private var activeDownloadCall: Call? = null

    private val checkClient: OkHttpClient by lazy {
        HttpClients.standardClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        HttpClients.standardClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Reads the installed app's versionName and versionCode directly from PackageManager
     * at runtime (never hardcoded).
     */
    fun readInstalledVersion(context: Context): InstalledVersion {
        return try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            InstalledVersion(
                versionName = info.versionName?.trim().orEmpty(),
                versionCode = PackageInfoCompat.getLongVersionCode(info),
            )
        } catch (_: Exception) {
            InstalledVersion(versionName = "", versionCode = 0L)
        }
    }

    fun checkForUpdates(context: Context, manual: Boolean) {
        val appCtx = context.applicationContext
        if (!manual && !autoCheckAttemptedThisProcess.compareAndSet(false, true)) {
            return
        }
        val current = _uiState.value
        if (current is UpdateUiState.Downloading ||
            current is UpdateUiState.ReadyToInstall ||
            current is UpdateUiState.NeedsInstallPermission
        ) {
            return
        }
        if (!manual && (current is UpdateUiState.Available || current is UpdateUiState.Checking)) {
            return
        }
        if (manual && current is UpdateUiState.Checking) {
            return
        }

        checkJob?.cancel()
        checkJob = scope.launch {
            try {
                AppStartupCoordinator.awaitCoreStorageReady()
                PrefsStore.init(appCtx)

                val nowMs = System.currentTimeMillis()
                if (!manual) {
                    val allowed = AppUpdateLogic.shouldRunAutoCheck(
                        autoCheckEnabled = PrefsStore.isAutoUpdateCheckEnabled(),
                        lastCheckedAtMs = PrefsStore.getLastUpdateCheckAtMs(),
                        nowMs = nowMs,
                    )
                    if (!allowed) return@launch
                } else {
                    _uiState.value = UpdateUiState.Checking
                }

                val installed = readInstalledVersion(appCtx)
                val request = Request.Builder()
                    .url(AppUpdateLogic.LATEST_RELEASE_URL)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MyMovieHouse-Android/${installed.versionName.ifBlank { "0" }}")
                    .build()

                val (statusCode, body) = executeTextRequest(checkClient, request)
                if (statusCode == 403 || statusCode == 429) {
                    PrefsStore.setLastUpdateCheckAtMs(System.currentTimeMillis())
                }
                if (statusCode !in 200..299 || body.isNullOrBlank()) {
                    AppLogger.w(TAG, "release check failed manual=$manual status=$statusCode")
                    if (manual) {
                        _uiState.value = UpdateUiState.Idle
                        _toastEvents.tryEmit("Could not check for updates (HTTP $statusCode)")
                    }
                    return@launch
                }

                PrefsStore.setLastUpdateCheckAtMs(System.currentTimeMillis())

                val release = AppUpdateLogic.parseReleaseJson(body)
                if (release == null) {
                    AppLogger.w(TAG, "release JSON invalid or non-stable")
                    if (manual) {
                        _uiState.value = UpdateUiState.Idle
                        _toastEvents.tryEmit("No release info available right now")
                    }
                    return@launch
                }

                if (!AppUpdateLogic.isNewerVersion(release.tagName, installed.versionName)) {
                    AppLogger.d(TAG, "up to date installed=${installed.versionName} latest=${release.tagName}")
                    if (manual) {
                        _uiState.value = UpdateUiState.Idle
                        val label = installed.versionName.ifBlank { release.version.toDisplayString() }
                        _toastEvents.tryEmit("You're up to date (v$label)")
                    }
                    return@launch
                }

                val asset = AppUpdateLogic.selectApkAsset(release.assets, Build.SUPPORTED_ABIS)
                if (asset == null || !AppUpdateLogic.isAllowedDownloadUrl(asset.downloadUrl)) {
                    AppLogger.w(TAG, "no compatible APK asset for ${Build.SUPPORTED_ABIS.joinToString()}")
                    if (manual) {
                        _uiState.value = UpdateUiState.Idle
                        _toastEvents.tryEmit("No compatible APK found for this device")
                    }
                    return@launch
                }

                if (!manual && dismissedTagThisSession == release.tagName) {
                    return@launch
                }

                _uiState.value = UpdateUiState.Available(release = release, asset = asset)
            } catch (ce: CancellationException) {
                if (manual && _uiState.value is UpdateUiState.Checking) {
                    _uiState.value = UpdateUiState.Idle
                }
                throw ce
            } catch (e: Exception) {
                AppLogger.w(TAG, "release check error manual=$manual err=${e.javaClass.simpleName}")
                if (manual) {
                    _uiState.value = UpdateUiState.Idle
                    _toastEvents.tryEmit("Unable to check for updates. Check your connection.")
                }
            }
        }
    }

    fun dismissForSession() {
        val current = _uiState.value
        val tag = when (current) {
            is UpdateUiState.Available -> current.release.tagName
            is UpdateUiState.ReadyToInstall -> current.release.tagName
            is UpdateUiState.NeedsInstallPermission -> current.release.tagName
            is UpdateUiState.Error -> current.release.tagName
            else -> null
        }
        if (tag != null) {
            dismissedTagThisSession = tag
        }
        if (current is UpdateUiState.Downloading) {
            cancelDownload()
        } else {
            _uiState.value = UpdateUiState.Idle
        }
    }

    fun startDownload(context: Context) {
        val appCtx = context.applicationContext
        val (release, asset) = when (val s = _uiState.value) {
            is UpdateUiState.Available -> s.release to s.asset
            is UpdateUiState.Error -> s.release to s.asset
            else -> return
        }

        if (!AppUpdateLogic.isAllowedDownloadUrl(asset.downloadUrl)) {
            _uiState.value = UpdateUiState.Error(release, asset, "Blocked untrusted update URL.")
            return
        }

        activeDownloadCall?.cancel()
        activeDownloadCall = null
        downloadJob?.cancel()

        _uiState.value = UpdateUiState.Downloading(
            release = release,
            asset = asset,
            downloadedBytes = 0L,
            totalBytes = asset.sizeBytes.coerceAtLeast(0L),
            progressPercent = 0,
        )

        downloadJob = scope.launch {
            val updatesDir = File(appCtx.cacheDir, UPDATES_SUBDIR)
            if (!updatesDir.exists()) updatesDir.mkdirs()
            // Remove only stale APK/part files inside cacheDir/updates/.
            updatesDir.listFiles()?.forEach { existing ->
                if (existing.isFile && (existing.name.endsWith(".apk") || existing.name.endsWith(".part"))) {
                    try {
                        existing.delete()
                    } catch (_: Exception) {
                    }
                }
            }

            val safeVersion = release.version.toDisplayString()
            val targetFile = File(updatesDir, "update-$safeVersion.apk")
            val partFile = File(updatesDir, "update-$safeVersion.apk.part")
            val request = Request.Builder()
                .url(asset.downloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "MyMovieHouse-Android")
                .build()
            val call = downloadClient.newCall(request)
            activeDownloadCall = call

            try {
                call.execute().use { response ->
                    currentCoroutineContext().ensureActive()
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    if (!response.request.url.isHttps) {
                        throw IOException("Insecure redirect blocked")
                    }
                    val body = response.body ?: throw IOException("Empty response body")
                    val reportedTotal = if (asset.sizeBytes > 0L) {
                        asset.sizeBytes
                    } else {
                        body.contentLength().coerceAtLeast(0L)
                    }

                    var written = 0L
                    var lastPercent = -1
                    var lastEmitMs = 0L
                    val buffer = ByteArray(16 * 1024)

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                written += read

                                val now = System.currentTimeMillis()
                                val percent = if (reportedTotal > 0L) {
                                    ((written * 100L) / reportedTotal).toInt().coerceIn(0, 100)
                                } else {
                                    0
                                }
                                if (percent != lastPercent && (now - lastEmitMs >= 100L || percent == 100)) {
                                    lastPercent = percent
                                    lastEmitMs = now
                                    _uiState.value = UpdateUiState.Downloading(
                                        release = release,
                                        asset = asset,
                                        downloadedBytes = written,
                                        totalBytes = reportedTotal,
                                        progressPercent = percent,
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    val actualSize = partFile.length()
                    if (!AppUpdateLogic.verifyDownloadedFileSize(actualSize, asset.sizeBytes)) {
                        try { partFile.delete() } catch (_: Exception) {}
                        val expectedLabel = AppUpdateLogic.formatBytes(asset.sizeBytes)
                        val actualLabel = AppUpdateLogic.formatBytes(actualSize)
                        _uiState.value = UpdateUiState.Error(
                            release = release,
                            asset = asset,
                            message = "File size mismatch ($actualLabel downloaded, expected $expectedLabel). Please retry.",
                        )
                        return@launch
                    }

                    if (targetFile.exists()) {
                        try { targetFile.delete() } catch (_: Exception) {}
                    }
                    val renamed = partFile.renameTo(targetFile)
                    if (!renamed) {
                        partFile.copyTo(targetFile, overwrite = true)
                        try { partFile.delete() } catch (_: Exception) {}
                    }

                    _uiState.value = UpdateUiState.ReadyToInstall(
                        release = release,
                        asset = asset,
                        apkFile = targetFile,
                    )
                }
            } catch (ce: CancellationException) {
                try { partFile.delete() } catch (_: Exception) {}
                throw ce
            } catch (e: Exception) {
                try { partFile.delete() } catch (_: Exception) {}
                val wasCanceled = call.isCanceled() || !currentCoroutineContext().isActive
                if (!wasCanceled) {
                    AppLogger.w(TAG, "APK download failed err=${e.javaClass.simpleName}")
                    val detail = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Network error"
                    _uiState.value = UpdateUiState.Error(
                        release = release,
                        asset = asset,
                        message = "Download failed: $detail",
                    )
                }
            } finally {
                if (activeDownloadCall === call) {
                    activeDownloadCall = null
                }
            }
        }
    }

    fun cancelDownload() {
        val call = activeDownloadCall
        activeDownloadCall = null
        try {
            call?.cancel()
        } catch (_: Exception) {
        }
        downloadJob?.cancel()
        downloadJob = null
        _uiState.value = UpdateUiState.Idle
    }

    /**
     * Launches the Android package installer for the verified APK.
     * Returns `true` if the installer intent started, or `false` if the user must
     * first grant "Install unknown apps" permission (state moves to [UpdateUiState.NeedsInstallPermission]).
     */
    fun launchInstall(context: Context): Boolean {
        val (release, asset, apkFile) = when (val s = _uiState.value) {
            is UpdateUiState.ReadyToInstall -> Triple(s.release, s.asset, s.apkFile)
            is UpdateUiState.NeedsInstallPermission -> Triple(s.release, s.asset, s.apkFile)
            else -> return true
        }

        if (!apkFile.isFile || !AppUpdateLogic.verifyDownloadedFileSize(apkFile.length(), asset.sizeBytes)) {
            _uiState.value = UpdateUiState.Error(
                release = release,
                asset = asset,
                message = "Update package is missing or incomplete. Please download again.",
            )
            return true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            _uiState.value = UpdateUiState.NeedsInstallPermission(release, asset, apkFile)
            return false
        }

        return try {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            _uiState.value = UpdateUiState.Idle
            true
        } catch (e: Exception) {
            AppLogger.w(TAG, "failed to launch installer err=${e.javaClass.simpleName}")
            _uiState.value = UpdateUiState.Error(
                release = release,
                asset = asset,
                message = "Could not open the package installer.",
            )
            true
        }
    }

    fun onResumeFromInstallPermission(context: Context, silentIfDenied: Boolean = false) {
        val current = _uiState.value as? UpdateUiState.NeedsInstallPermission ?: return
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
        if (canInstall) {
            _uiState.value = UpdateUiState.ReadyToInstall(current.release, current.asset, current.apkFile)
            launchInstall(context)
        } else if (!silentIfDenied) {
            _toastEvents.tryEmit("Allow \"Install unknown apps\" to install updates")
        }
    }

    private suspend fun executeTextRequest(
        client: OkHttpClient,
        request: Request,
    ): Pair<Int, String?> = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation {
            try {
                call.cancel()
            } catch (_: Exception) {
            }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { resp ->
                        val body = resp.body?.string()
                        if (cont.isActive) {
                            cont.resume(resp.code to body)
                        }
                    }
                } catch (e: Exception) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }
            }
        })
    }
}
