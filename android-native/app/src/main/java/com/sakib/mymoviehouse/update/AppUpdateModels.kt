package com.sakib.mymoviehouse.update

import com.google.gson.JsonParser
import java.net.URI
import java.util.Locale

data class AppVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<AppVersion> {

    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    fun toDisplayString(): String = "$major.$minor.$patch"
}

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

data class ReleaseInfo(
    val tagName: String,
    val version: AppVersion,
    val releaseNotes: String,
    val assets: List<ReleaseAsset>,
)

data class InstalledVersion(
    val versionName: String,
    val versionCode: Long,
)

/**
 * Pure Kotlin update-check rules (no Android framework dependencies) so version
 * comparison, ABI selection, throttle timing, JSON parsing, and file size checks
 * are covered directly by JVM unit tests.
 */
object AppUpdateLogic {

    const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/sakiburrahman263967/house/releases/latest"

    const val THROTTLE_INTERVAL_MS: Long = 6L * 60L * 60L * 1000L

    private val VERSION_REGEX = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)$")

    fun parseVersion(raw: String?): AppVersion? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.startsWith('v') || trimmed.startsWith('V')) {
            trimmed.substring(1)
        } else {
            trimmed
        }
        val match = VERSION_REGEX.matchEntire(normalized) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: return null
        return AppVersion(major = major, minor = minor, patch = patch)
    }

    /**
     * Returns true only when both versions parse cleanly and [remoteTag] is strictly
     * newer than [installedVersionName].
     */
    fun isNewerVersion(remoteTag: String?, installedVersionName: String?): Boolean {
        val remote = parseVersion(remoteTag) ?: return false
        val installed = parseVersion(installedVersionName) ?: return false
        return remote > installed
    }

    fun shouldRunAutoCheck(
        autoCheckEnabled: Boolean,
        lastCheckedAtMs: Long,
        nowMs: Long,
        intervalMs: Long = THROTTLE_INTERVAL_MS,
    ): Boolean {
        if (!autoCheckEnabled) return false
        if (lastCheckedAtMs <= 0L) return true
        if (nowMs < lastCheckedAtMs) return true
        return (nowMs - lastCheckedAtMs) >= intervalMs
    }

    /**
     * Selects the best APK asset matching [supportedAbis], preferring `arm64-v8a`
     * over `armeabi-v7a` when supported, then falling back to other listed ABIs
     * or a universal APK. Never returns an incompatible-ABI APK.
     */
    fun selectApkAsset(
        assets: List<ReleaseAsset>,
        supportedAbis: Array<String>,
    ): ReleaseAsset? {
        val apkAssets = assets.filter {
            it.name.trim().lowercase(Locale.US).endsWith(".apk") && it.downloadUrl.isNotBlank()
        }
        if (apkAssets.isEmpty() || supportedAbis.isEmpty()) return null

        val abisLower = supportedAbis
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
        if (abisLower.isEmpty()) return null

        val priorityOrder = buildList {
            if ("arm64-v8a" in abisLower) add("arm64-v8a")
            if ("armeabi-v7a" in abisLower) add("armeabi-v7a")
            for (abi in abisLower) {
                if (abi !in this) add(abi)
            }
        }

        for (abi in priorityOrder) {
            val match = apkAssets.firstOrNull { it.name.lowercase(Locale.US).contains(abi) }
            if (match != null) return match
        }

        return apkAssets.firstOrNull { isUniversalApkName(it.name) }
    }

    private fun isUniversalApkName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.contains("universal") &&
            !lower.contains("arm64") &&
            !lower.contains("armeabi") &&
            !lower.contains("x86")
    }

    fun isAllowedDownloadUrl(url: String): Boolean {
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return false
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US)?.trim().orEmpty()
        return host == "github.com" ||
            host == "api.github.com" ||
            host == "githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
    }

    fun verifyDownloadedFileSize(actualBytes: Long, expectedBytes: Long): Boolean {
        if (expectedBytes <= 0L) return actualBytes > 0L
        return actualBytes == expectedBytes
    }

    fun parseReleaseJson(json: String): ReleaseInfo? {
        val root = try {
            val element = JsonParser.parseString(json)
            if (element.isJsonObject) element.asJsonObject else return null
        } catch (_: Exception) {
            return null
        }
        val isDraft = try {
            root.get("draft")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
        } catch (_: Exception) {
            false
        }
        val isPrerelease = try {
            root.get("prerelease")?.takeIf { it.isJsonPrimitive }?.asBoolean == true
        } catch (_: Exception) {
            false
        }
        if (isDraft || isPrerelease) return null

        val tagName = try {
            root.get("tag_name")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
        val version = parseVersion(tagName) ?: return null

        val releaseNotes = try {
            root.get("body")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }

        val assetsArray = try {
            root.get("assets")?.takeIf { it.isJsonArray }?.asJsonArray
        } catch (_: Exception) {
            null
        }

        val assets = buildList {
            if (assetsArray != null) {
                for (item in assetsArray) {
                    if (!item.isJsonObject) continue
                    val obj = item.asJsonObject
                    val name = try {
                        obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                    val downloadUrl = try {
                        obj.get("browser_download_url")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                    val size = try {
                        obj.get("size")?.takeIf { it.isJsonPrimitive }?.asLong ?: -1L
                    } catch (_: Exception) {
                        -1L
                    }
                    if (name.isNotEmpty() && downloadUrl.isNotEmpty()) {
                        add(ReleaseAsset(name = name, downloadUrl = downloadUrl, sizeBytes = size))
                    }
                }
            }
        }

        return ReleaseInfo(
            tagName = tagName,
            version = version,
            releaseNotes = releaseNotes,
            assets = assets,
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
