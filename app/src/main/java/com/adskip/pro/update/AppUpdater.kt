package com.adskip.pro.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val tagName: String,
    val changelog: String,
    val sizeBytes: Long,
    val sha256: String,
    val downloadUrl: String,
    val releaseUrl: String,
)

sealed class UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult()
    data class UpToDate(val latestVersionName: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class DownloadResult {
    data class Success(val apkFile: File) : DownloadResult()
    data class Failure(val message: String) : DownloadResult()
}

/**
 * 米跳跳软件内更新器：
 * - 通过 Cloudflare Worker `/api/latest` 检查最新版本，无直连 GitHub 限流问题；
 * - 流式下载到应用私有 `cacheDir/updates/`，实时回调字节与百分比进度；
 * - 若接口下发了 `sha256`，自动校验完整性防损坏或篡改；
 * - 通过 `FileProvider` 安全拉起系统安装器完成覆盖更新。
 */
object AppUpdater {

    private const val UPDATE_DIR = "updates"

    fun cleanupOldApks(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, UPDATE_DIR)
            if (!dir.exists()) return
            dir.listFiles()?.forEach { f ->
                runCatching { f.delete() }
            }
        }
    }

    fun parseVersionCodeFromTag(tag: String): Int {
        val m = Regex("v?(\\d+)\\.(\\d+)(?:\\.(\\d+))?", RegexOption.IGNORE_CASE).find(tag.trim())
            ?: return 0
        val major = m.groupValues[1].toIntOrNull() ?: 0
        val minor = m.groupValues[2].toIntOrNull() ?: 0
        val patch = m.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
        return major * 10000 + minor * 100 + patch
    }

    suspend fun checkForUpdate(
        baseUrl: String,
        currentVersionCode: Int,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) {
            return@withContext UpdateCheckResult.Error("尚未配置更新通道地址")
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$cleanBase/api/latest").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                .orEmpty()

            if (code == 404) {
                return@withContext UpdateCheckResult.Error("云端暂无已发布的更新版本")
            }
            if (code !in 200..299) {
                val err = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
                return@withContext UpdateCheckResult.Error(err.ifBlank { "检查更新失败 (HTTP $code)" })
            }

            val json = JSONObject(body)
            val tagName = json.optString("tagName")
            val versionName = json.optString("versionName").ifBlank { tagName.removePrefix("v") }
            val remoteCode = json.optInt("versionCode", 0).let {
                if (it > 0) it else parseVersionCodeFromTag(tagName.ifBlank { versionName })
            }
            val dlUrl = json.optString("downloadUrl").ifBlank { "$cleanBase/api/download" }

            if (remoteCode > currentVersionCode && json.optBoolean("ok", true)) {
                UpdateCheckResult.Available(
                    UpdateInfo(
                        versionCode = remoteCode,
                        versionName = versionName.ifBlank { "新版" },
                        tagName = tagName,
                        changelog = json.optString("changelog", "常规体验优化与问题修复").trim(),
                        sizeBytes = json.optLong("sizeBytes", 0L),
                        sha256 = json.optString("sha256", "").trim().lowercase(),
                        downloadUrl = dlUrl,
                        releaseUrl = json.optString("releaseUrl", ""),
                    ),
                )
            } else {
                UpdateCheckResult.UpToDate(versionName.ifBlank { "当前版本" })
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error("网络连接失败: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadAndVerify(
        context: Context,
        info: UpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): DownloadResult = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, UPDATE_DIR).apply { mkdirs() }
        val safeVer = info.versionName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val partFile = File(dir, "mitiaotiao-$safeVer.apk.part")
        val targetFile = File(dir, "mitiaotiao-$safeVer.apk")
        runCatching { partFile.delete() }
        runCatching { targetFile.delete() }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(info.downloadUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext DownloadResult.Failure("下载失败 (HTTP $code)")
            }

            val total = conn.contentLengthLong.takeIf { it > 0L } ?: info.sizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastReportAt = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportAt >= 80L || (total > 0L && downloaded >= total)) {
                            lastReportAt = now
                            withContext(Dispatchers.Main) {
                                onProgress(downloaded, total)
                            }
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded < 64 * 1024L) {
                partFile.delete()
                return@withContext DownloadResult.Failure("下载文件异常过小，已中止安装")
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (info.sha256.isNotBlank() && !actualSha.equals(info.sha256, ignoreCase = true)) {
                partFile.delete()
                return@withContext DownloadResult.Failure("安装包 SHA-256 校验未通过，请重试")
            }

            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            DownloadResult.Success(targetFile)
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            DownloadResult.Failure("下载出错: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallUnknownApps(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }

    fun launchInstaller(context: Context, apkFile: File): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
