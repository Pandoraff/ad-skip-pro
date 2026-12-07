package com.adskip.pro.report

import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

enum class ReportKind(val apiValue: String, val label: String) {
    FALSE_POSITIVE("false-positive", "误识别"),
    ACTION_FAILED("action-failed", "识别到但操作未成功"),
    MISSED_AD("missed-ad", "漏识别"),
    ;

    companion object {
        fun fromApiValue(v: String): ReportKind =
            entries.firstOrNull { it.apiValue == v } ?: MISSED_AD
    }
}

data class ReportRequest(
    val kind: ReportKind,
    val title: String,
    val packageName: String,
    val moduleId: String,
    val ruleId: String,
    val bodyMarkdown: String,
    val labels: List<String>,
)

sealed class ReportResult {
    data class Success(val issueUrl: String, val issueNumber: Int?) : ReportResult()
    data class Failure(val message: String) : ReportResult()
}

/**
 * 通过用户部署的 Cloudflare Worker 代理将脱敏问题自动提交为 GitHub Issue。
 * - App 端绝不持有 GitHub Personal Access Token（安全存放在 Worker Secret 中）；
 * - 仅在用户明确点击「提交」时发起唯一一次 HTTPS POST 请求；
 * - 未配置网关时可无缝回退为「复制脱敏报告」手动贴到 GitHub Issues。
 */
object GitHubReportUploader {

    fun deviceSummary(): String =
        "${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"

    suspend fun upload(
        gatewayUrl: String,
        gatewayKey: String,
        request: ReportRequest,
    ): ReportResult = withContext(Dispatchers.IO) {
        val endpoint = gatewayUrl.trim()
        if (endpoint.isEmpty()) {
            return@withContext ReportResult.Failure("尚未配置上报网关 URL（可在「设置 → GitHub 上报网关」中配置，或点「复制报告」手动提交）")
        }
        if (!endpoint.startsWith("https://") && !endpoint.startsWith("http://")) {
            return@withContext ReportResult.Failure("上报网关地址必须以 https:// 开头")
        }

        val payload = JSONObject().apply {
            put("kind", request.kind.apiValue)
            put("title", request.title)
            put("packageName", request.packageName)
            put("moduleId", request.moduleId)
            put("ruleId", request.ruleId)
            put("body", request.bodyMarkdown)
            put("labels", JSONArray(request.labels))
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (gatewayKey.isNotBlank()) {
                    setRequestProperty("X-Report-Key", gatewayKey.trim())
                }
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }
            val code = conn.responseCode
            val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                .orEmpty()

            if (code in 200..299) {
                val json = runCatching { JSONObject(respText) }.getOrNull()
                val issueUrl = json?.optString("issueUrl").orEmpty()
                val issueNumber = json?.optInt("issueNumber", -1)?.takeIf { it > 0 }
                ReportResult.Success(issueUrl = issueUrl, issueNumber = issueNumber)
            } else {
                val errMsg = runCatching { JSONObject(respText).optString("error") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: "HTTP $code: ${respText.take(120)}"
                ReportResult.Failure(errMsg)
            }
        } catch (e: Exception) {
            ReportResult.Failure("网络请求失败: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }
}
