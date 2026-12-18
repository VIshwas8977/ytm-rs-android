package com.grapedjuice.ytmrs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class AppReleaseInfo(
    val tagName: String,
    val title: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val htmlUrl: String,
)

data class AppUpdateState(
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val checkedOnce: Boolean = false,
    val availableUpdate: AppReleaseInfo? = null,
    val downloadedApkPath: String? = null,
    val needsInstallPermission: Boolean = false,
    val error: String? = null,
)

internal object AppUpdater {
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/VIshwas8977/ytm-rs-android/releases/latest"
    private const val UPDATES_SUBDIR = "updates"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun installedVersionName(context: Context): String {
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.4.2-android.10"
    }

    fun checkForUpdate(currentVersionName: String): AppReleaseInfo? {
        val req = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ytm-rs-android/$currentVersionName")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub returned HTTP ${resp.code}")
            }
            val bodyStr = resp.body?.string() ?: throw IllegalStateException("Empty release response")
            val json = JSONObject(bodyStr)
            val tagName = json.optString("tag_name").trim()
            if (tagName.isBlank()) throw IllegalStateException("Release tag missing")

            if (compareVersions(tagName, currentVersionName) <= 0) {
                return null
            }

            val assets = json.optJSONArray("assets")
            var chosenUrl: String? = null
            var chosenName = "ytm-rs-$tagName.apk"
            var chosenSize = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name")
                    val dlUrl = a.optString("browser_download_url")
                    if (name.endsWith(".apk", ignoreCase = true) && dlUrl.isNotBlank()) {
                        val isArm64 = name.contains("arm64", ignoreCase = true)
                        if (chosenUrl == null || isArm64) {
                            chosenUrl = dlUrl
                            chosenName = name
                            chosenSize = a.optLong("size", 0L)
                            if (isArm64) break
                        }
                    }
                }
            }

            val apkUrl = chosenUrl
                ?: throw IllegalStateException("No APK asset found on release $tagName")

            return AppReleaseInfo(
                tagName = tagName,
                title = json.optString("name").ifBlank { tagName },
                notes = json.optString("body").trim(),
                apkUrl = apkUrl,
                apkName = chosenName,
                apkSizeBytes = chosenSize,
                htmlUrl = json.optString("html_url"),
            )
        }
    }

    fun downloadApk(
        context: Context,
        release: AppReleaseInfo,
        onProgress: (Long, Long) -> Unit,
    ): File {
        val updatesDir = File(context.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }
        updatesDir.listFiles()?.forEach { old ->
            if (old.name != release.apkName) {
                old.delete()
            }
        }

        val safeName = release.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val destFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")
        partFile.delete()

        val req = Request.Builder()
            .url(release.apkUrl)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", "ytm-rs-android")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Download failed (HTTP ${resp.code})")
            }
            val body = resp.body ?: throw IllegalStateException("Empty APK download")
            val total = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
            var readTotal = 0L
            val buf = ByteArray(32 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        readTotal += n
                        onProgress(readTotal, total)
                    }
                }
            }
        }

        if (!partFile.exists() || partFile.length() < 1024L) {
            partFile.delete()
            throw IllegalStateException("Downloaded APK file is incomplete")
        }

        // Verify ZIP/APK magic bytes ("PK")
        val header = ByteArray(2)
        partFile.inputStream().use { it.read(header) }
        if (header[0] != 'P'.code.toByte() || header[1] != 'K'.code.toByte()) {
            partFile.delete()
            throw IllegalStateException("Downloaded file is not a valid APK")
        }

        destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
        return destFile
    }

    /**
     * Launches Android's package installer for `apkFile`.
     * Returns `true` if the installer was launched, or `false` if the user must first allow
     * "Install unknown apps" in system settings (which is opened automatically).
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (!apkFile.isFile) return false
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(permIntent)
            return false
        }

        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }

    internal fun compareVersions(remoteRaw: String, localRaw: String): Int {
        val remoteParts = extractNumericSegments(remoteRaw)
        val localParts = extractNumericSegments(localRaw)
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }

    private fun extractNumericSegments(raw: String): List<Int> {
        return Regex("\\d+")
            .findAll(raw.removePrefix("v").removePrefix("V"))
            .mapNotNull { it.value.toIntOrNull() }
            .toList()
    }
}
