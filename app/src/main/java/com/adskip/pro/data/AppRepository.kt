package com.adskip.pro.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.adskip.pro.BuildConfig
import com.adskip.pro.core.detect.DetectionEngine
import com.adskip.pro.core.model.AppPolicy
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.core.model.ExecutionOutcome
import com.adskip.pro.core.model.FeedbackStatus
import com.adskip.pro.core.model.PendingReportRecord
import com.adskip.pro.core.model.SkipHistoryRecord
import com.adskip.pro.core.model.SuppressionRule
import com.adskip.pro.core.policy.AppPolicyRouter
import com.adskip.pro.core.policy.RulePresets
import com.adskip.pro.core.policy.SuppressionMatcher
import com.adskip.pro.core.rules.RuleRegistry
import com.adskip.pro.report.Desensitizer
import com.adskip.pro.report.GitHubReportUploader
import com.adskip.pro.report.ReportKind
import com.adskip.pro.report.ReportRequest
import com.adskip.pro.report.ReportResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val isSystemApp: Boolean,
)

data class LiveDebugState(
    val packageName: String = "",
    val routeMode: String = "",
    val activeModules: String = "",
    val nodesSummary: String = "",
    val decisionSummary: String = "等待事件…",
    val visionSummary: String = "",
    val updatedAt: Long = 0L,
)

sealed class SubmitOutcome {
    data class Sent(val issueUrl: String, val issueNumber: Int?) : SubmitOutcome()
    data class QueuedOffline(val reason: String) : SubmitOutcome()
    data class NotConfigured(val message: String) : SubmitOutcome()
}

/**
 * 全局应用仓库：统一驱动 DetectionEngine 内存路由缓存、SQLite 持久化、离线补发队列与 Compose UI 状态流。
 */
class AppRepository(context: Context) {
    private val appContext = context.applicationContext
    val db = AdSkipDatabase(appContext)
    val prefs = PrefsManager(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val allModules = RuleRegistry.createAllModules()
    val router = AppPolicyRouter(allModules, selfPackageName = appContext.packageName)
    val suppressionMatcher = SuppressionMatcher()
    val engine = DetectionEngine(router = router, suppressionMatcher = suppressionMatcher)

    private val _policies = MutableStateFlow<List<AppPolicy>>(emptyList())
    val policies: StateFlow<List<AppPolicy>> = _policies.asStateFlow()

    private val _history = MutableStateFlow<List<SkipHistoryRecord>>(emptyList())
    val history: StateFlow<List<SkipHistoryRecord>> = _history.asStateFlow()

    private val _suppressions = MutableStateFlow<List<SuppressionRule>>(emptyList())
    val suppressions: StateFlow<List<SuppressionRule>> = _suppressions.asStateFlow()

    private val _pendingReportCount = MutableStateFlow(0)
    val pendingReportCount: StateFlow<Int> = _pendingReportCount.asStateFlow()

    private val _liveDebug = MutableStateFlow(LiveDebugState())
    val liveDebug: StateFlow<LiveDebugState> = _liveDebug.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val appMetaCache = mutableMapOf<String, Pair<String, String>>()

    init {
        initializeSync()
    }

    private fun initializeSync() {
        val now = System.currentTimeMillis()
        if (!prefs.seedInitialized) {
            RulePresets.defaultSeedPolicies(now).forEach { db.upsertPolicy(it) }
            prefs.seedInitialized = true
        }
        db.pruneHistoryOlderThan(now)
        reloadAllSync()
        scope.launch {
            refreshInstalledApps()
            flushPendingReports()
        }
    }

    fun reloadAllSync() {
        val pList = db.getAllPolicies()
        val sList = db.getAllSuppressions()
        val hList = db.queryRecentHistory(limit = 500)
        val pendingCount = db.getPendingReports(limit = 100).size
        router.updatePolicies(
            policies = pList,
            genericEnabled = prefs.genericModeEnabled,
            genericModuleIds = prefs.genericModuleIds,
            customKeywords = prefs.globalCustomKeywordList(),
        )
        suppressionMatcher.updateRules(sList)
        _policies.value = pList
        _suppressions.value = sList
        _history.value = hList
        _pendingReportCount.value = pendingCount
    }

    fun refreshRouterFromPrefs() {
        router.updatePolicies(
            policies = _policies.value,
            genericEnabled = prefs.genericModeEnabled,
            genericModuleIds = prefs.genericModuleIds,
            customKeywords = prefs.globalCustomKeywordList(),
        )
    }

    fun savePolicy(policy: AppPolicy) {
        scope.launch {
            db.upsertPolicy(policy.copy(updatedAt = System.currentTimeMillis()))
            reloadAllSync()
        }
    }

    fun removePolicy(packageName: String) {
        scope.launch {
            db.deletePolicy(packageName)
            reloadAllSync()
        }
    }

    /** 写入一条历史记录（含成功 / 操作失败 / 未生效），回调返回新插入 ID 供后续实效回检更新 */
    fun recordSkipAsync(record: SkipHistoryRecord, onInserted: ((Long) -> Unit)? = null) {
        scope.launch {
            val now = System.currentTimeMillis()
            val id = db.insertHistory(record)
            db.pruneHistoryOlderThan(now)
            _history.value = db.queryRecentHistory(limit = 500)
            onInserted?.invoke(id)

            // 操作直接失败时，若开启了无感自动诊断上报，自动去重入队
            if (record.execOutcome == ExecutionOutcome.ACTION_FAILED) {
                autoReportActionFailureInternal(record.copy(id = id), "动作调用直接返回失败")
            }
        }
    }

    /** 实效回检：发现上一次操作发出后广告仍在原地重试 -> 将原历史记录标记为 INEFFECTIVE */
    fun markHistoryIneffectiveAsync(recordId: Long, detail: String, repeatCount: Int) {
        scope.launch {
            db.updateHistoryOutcome(recordId, ExecutionOutcome.INEFFECTIVE, detail)
            val refreshed = db.queryRecentHistory(limit = 500)
            _history.value = refreshed
            // 连续 3 次仍未划走/关掉 -> 触发一次无感自动诊断上报
            if (repeatCount == 3) {
                refreshed.firstOrNull { it.id == recordId }?.let { rec ->
                    autoReportActionFailureInternal(rec, "连续重试 $repeatCount 次仍停留在同一广告页")
                }
            }
        }
    }

    /**
     * 统一零配置上报入口：
     * - 自动使用编译期内置默认网关（或开发者覆写网关），用户无需填写任何 URL；
     * - 若当前网络波动/离线，自动存入本地待发队列，待恢复联网时无感补发。
     */
    suspend fun submitOrEnqueueReport(
        request: ReportRequest,
        linkedHistoryId: Long = 0L,
    ): SubmitOutcome {
        val url = prefs.effectiveReportGatewayUrl
        val key = prefs.effectiveReportGatewayKey
        if (url.isBlank()) {
            return SubmitOutcome.NotConfigured("当前安装包未内置默认上报网关，点「复制报告」即可手动粘贴，或在设置→高级中配置网关")
        }
        return when (val res = GitHubReportUploader.upload(url, key, request)) {
            is ReportResult.Success -> {
                if (linkedHistoryId > 0L) {
                    withContext(Dispatchers.IO) {
                        db.updateHistoryFeedbackStatus(linkedHistoryId, FeedbackStatus.REPORTED)
                        _history.value = db.queryRecentHistory(limit = 500)
                    }
                }
                SubmitOutcome.Sent(res.issueUrl, res.issueNumber)
            }
            is ReportResult.Failure -> {
                withContext(Dispatchers.IO) {
                    db.enqueuePendingReport(
                        PendingReportRecord(
                            kind = request.kind.apiValue,
                            title = request.title,
                            packageName = request.packageName,
                            moduleId = request.moduleId,
                            ruleId = request.ruleId,
                            bodyMarkdown = request.bodyMarkdown,
                            labelsCsv = request.labels.joinToString(","),
                            linkedHistoryId = linkedHistoryId,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                    _pendingReportCount.value = db.getPendingReports(limit = 100).size
                }
                SubmitOutcome.QueuedOffline("当前无法送达，已自动加入离线补发队列（联网后自动重试）：${res.message}")
            }
        }
    }

    /**
     * 后台非阻塞上报：点击按钮后立即返回，网络请求在全局 IO 协程池执行（不卡弹窗、不随页面销毁取消）；
     * 若网络失败自动落盘离线队列，联网后自动补发。
     */
    fun submitReportInBackground(
        request: ReportRequest,
        linkedHistoryId: Long = 0L,
    ) {
        if (prefs.effectiveReportGatewayUrl.isBlank()) return
        scope.launch {
            submitOrEnqueueReport(request, linkedHistoryId)
        }
    }

    fun flushPendingReportsAsync() {
        scope.launch { flushPendingReports() }
    }

    private suspend fun flushPendingReports() {
        val url = prefs.effectiveReportGatewayUrl
        val key = prefs.effectiveReportGatewayKey
        if (url.isBlank()) return
        val items = db.getPendingReports(limit = 20)
        if (items.isEmpty()) return
        for (item in items) {
            val req = ReportRequest(
                kind = ReportKind.fromApiValue(item.kind),
                title = item.title,
                packageName = item.packageName,
                moduleId = item.moduleId,
                ruleId = item.ruleId,
                bodyMarkdown = item.bodyMarkdown,
                labels = item.labelsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            )
            when (GitHubReportUploader.upload(url, key, req)) {
                is ReportResult.Success -> {
                    db.deletePendingReport(item.id)
                    if (item.linkedHistoryId > 0L) {
                        db.updateHistoryFeedbackStatus(item.linkedHistoryId, FeedbackStatus.REPORTED)
                    }
                }
                is ReportResult.Failure -> {
                    db.incrementPendingReportRetry(item.id)
                }
            }
        }
        _history.value = db.queryRecentHistory(limit = 500)
        _pendingReportCount.value = db.getPendingReports(limit = 100).size
    }

    /** 失败自动无感诊断上报（24 小时同类去重 + 仅使用脱敏摘要） */
    private suspend fun autoReportActionFailureInternal(record: SkipHistoryRecord, category: String) {
        if (!prefs.autoReportActionFailure || !prefs.isReportGatewayReady) return
        val dedupKey = "${record.packageName}_${record.ruleId}_${record.execOutcome.name}"
        if (!prefs.shouldAutoReport(dedupKey)) return

        val md = Desensitizer.buildActionFailedMarkdown(
            record = record,
            userCategory = category,
            userNote = "",
            appVersion = BuildConfig.VERSION_NAME,
            deviceInfo = GitHubReportUploader.deviceSummary(),
            autoReported = true,
        )
        val req = ReportRequest(
            kind = ReportKind.ACTION_FAILED,
            title = "[操作未成功] ${record.appName} (${record.packageName}) - ${record.ruleId}",
            packageName = record.packageName,
            moduleId = record.moduleId,
            ruleId = record.ruleId,
            bodyMarkdown = md,
            labels = listOf("action-failed", "pkg:${record.packageName}", "rule:${record.ruleId}"),
        )
        submitOrEnqueueReport(req, linkedHistoryId = record.id)
    }

    fun clearAllHistory() {
        scope.launch {
            db.clearHistory()
            _history.value = emptyList()
        }
    }

    fun markFalsePositiveExact(record: SkipHistoryRecord, note: String = "") {
        scope.launch {
            val sig = record.signature
            val rule = SuppressionRule(
                packageName = sig.packageName.ifEmpty { record.packageName },
                moduleId = sig.moduleId.ifEmpty { record.moduleId },
                ruleId = sig.ruleId.ifEmpty { record.ruleId },
                viewId = sig.viewId,
                normalizedText = sig.normalizedText,
                quantizedBounds = sig.quantizedBounds,
                note = note.ifBlank { "误识别放行: ${record.matchReason}" },
                createdAt = System.currentTimeMillis(),
            )
            db.insertSuppression(rule)
            db.updateHistoryFeedbackStatus(record.id, FeedbackStatus.MARKED_FALSE_POSITIVE)
            reloadAllSync()
        }
    }

    fun markFalsePositiveDisableRule(record: SkipHistoryRecord) {
        scope.launch {
            val existing = _policies.value.firstOrNull { it.packageName == record.packageName }
            val updated = if (existing != null) {
                existing.copy(
                    disabledRuleIds = existing.disabledRuleIds + record.ruleId,
                    updatedAt = System.currentTimeMillis(),
                )
            } else {
                AppPolicy(
                    packageName = record.packageName,
                    mode = AppPolicyMode.DEFAULT_GENERIC,
                    disabledRuleIds = setOf(record.ruleId),
                    updatedAt = System.currentTimeMillis(),
                )
            }
            db.upsertPolicy(updated)
            db.updateHistoryFeedbackStatus(record.id, FeedbackStatus.MARKED_FALSE_POSITIVE)
            reloadAllSync()
        }
    }

    fun markFalsePositiveBypassApp(record: SkipHistoryRecord) {
        scope.launch {
            db.upsertPolicy(
                AppPolicy(
                    packageName = record.packageName,
                    mode = AppPolicyMode.BYPASS,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            db.updateHistoryFeedbackStatus(record.id, FeedbackStatus.MARKED_FALSE_POSITIVE)
            reloadAllSync()
        }
    }

    fun markHistoryReported(recordId: Long) {
        scope.launch {
            db.updateHistoryFeedbackStatus(recordId, FeedbackStatus.REPORTED)
            _history.value = db.queryRecentHistory(limit = 500)
        }
    }

    fun deleteSuppression(id: Long) {
        scope.launch {
            db.deleteSuppression(id)
            reloadAllSync()
        }
    }

    fun updateLiveDebug(state: LiveDebugState) {
        _liveDebug.value = state
    }

    fun resolveAppMeta(packageName: String): Pair<String, String> {
        appMetaCache[packageName]?.let { return it }
        val pm = appContext.packageManager
        val meta = runCatching {
            val pkgInfo = pm.getPackageInfo(packageName, 0)
            val appName = pkgInfo.applicationInfo?.let { pm.getApplicationLabel(it).toString() } ?: packageName
            val ver = pkgInfo.versionName ?: "unknown"
            appName to ver
        }.getOrElse { packageName to "unknown" }
        appMetaCache[packageName] = meta
        return meta
    }

    suspend fun refreshInstalledApps() = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val list = runCatching {
            pm.getInstalledPackages(PackageManager.GET_META_DATA)
                .mapNotNull { pkgInfo ->
                    val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
                    val pkg = pkgInfo.packageName
                    if (pkg == appContext.packageName) return@mapNotNull null
                    val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                    InstalledAppInfo(
                        packageName = pkg,
                        appName = pm.getApplicationLabel(appInfo).toString(),
                        versionName = pkgInfo.versionName ?: "",
                        isSystemApp = isSys,
                    )
                }
                .sortedWith(compareBy<InstalledAppInfo> { it.isSystemApp }.thenBy { it.appName.lowercase() })
        }.getOrDefault(emptyList())
        _installedApps.value = list
    }
}
