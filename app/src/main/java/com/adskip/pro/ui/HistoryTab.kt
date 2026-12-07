package com.adskip.pro.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adskip.pro.BuildConfig
import com.adskip.pro.core.model.ExecutionOutcome
import com.adskip.pro.core.model.FeedbackStatus
import com.adskip.pro.core.model.SkipHistoryRecord
import com.adskip.pro.data.AppRepository
import com.adskip.pro.data.SubmitOutcome
import com.adskip.pro.report.Desensitizer
import com.adskip.pro.report.GitHubReportUploader
import com.adskip.pro.report.ReportKind
import com.adskip.pro.report.ReportRequest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryTab(repo: AppRepository) {
    val history by repo.history.collectAsState()
    val suppressions by repo.suppressions.collectAsState()
    var subTab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    // 0=全部, 1=仅失败/未生效, 2=已补正/已上报
    var filterMode by remember { mutableIntStateOf(0) }
    var inspectingRecord by remember { mutableStateOf<SkipHistoryRecord?>(null) }

    val failedCount = remember(history) {
        history.count { it.execOutcome != ExecutionOutcome.SUCCESS }
    }

    val filteredHistory = remember(history, search, filterMode) {
        history.filter { rec ->
            val passFilter = when (filterMode) {
                1 -> rec.execOutcome != ExecutionOutcome.SUCCESS
                2 -> rec.feedbackStatus != FeedbackStatus.NORMAL
                else -> true
            }
            val passSearch = search.isBlank() ||
                rec.appName.contains(search, true) ||
                rec.packageName.contains(search, true) ||
                rec.matchReason.contains(search, true) ||
                rec.ruleId.contains(search, true) ||
                rec.failureDetail.contains(search, true)
            passFilter && passSearch
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = subTab) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("7天历史(${history.size})") })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("误判豁免(${suppressions.size})") })
        }

        if (subTab == 0) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("按 App / 包名 / 规则 / 失败原因筛选") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = filterMode == 0, onClick = { filterMode = 0 }, label = { Text("全部 (${history.size})") })
                    FilterChip(selected = filterMode == 1, onClick = { filterMode = 1 }, label = { Text("失败/未生效 ($failedCount)") })
                    FilterChip(selected = filterMode == 2, onClick = { filterMode = 2 }, label = { Text("已处理") })
                }

                if (filteredHistory.isEmpty()) {
                    Text(
                        "暂无符合条件的历史记录。识别命中（含执行成功、操作失败、反复重试未生效）都会自动保留 7 天，便于排查。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filteredHistory, key = { it.id }) { rec ->
                            val isProblem = rec.execOutcome != ExecutionOutcome.SUCCESS
                            Card(
                                colors = if (isProblem) {
                                    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                                } else {
                                    CardDefaults.cardColors()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { inspectingRecord = rec },
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("${rec.appName} (${rec.targetAppVersion})", fontWeight = FontWeight.SemiBold)
                                        Text(formatTime(rec.timestamp), style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            "规则: ${rec.moduleId} / ${rec.ruleId}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = rec.execOutcome.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = when (rec.execOutcome) {
                                                ExecutionOutcome.SUCCESS -> MaterialTheme.colorScheme.primary
                                                ExecutionOutcome.ACTION_FAILED -> MaterialTheme.colorScheme.error
                                                ExecutionOutcome.INEFFECTIVE -> MaterialTheme.colorScheme.tertiary
                                            },
                                        )
                                    }
                                    Text("原因: ${rec.matchReason} · ${rec.actionType} ${rec.actionCoords}", style = MaterialTheme.typography.bodySmall)
                                    if (rec.failureDetail.isNotBlank()) {
                                        Text(
                                            "诊断: ${rec.failureDetail}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val statusLabel = when (rec.feedbackStatus) {
                                            FeedbackStatus.NORMAL -> if (isProblem) "点击可一键上报此操作失败" else "点击可标记误判或反馈没跳过"
                                            FeedbackStatus.MARKED_FALSE_POSITIVE -> "已标记误识别并本地放行"
                                            FeedbackStatus.REPORTED -> "已上报排查"
                                        }
                                        Text(
                                            statusLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (rec.feedbackStatus == FeedbackStatus.NORMAL) {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            } else {
                                                MaterialTheme.colorScheme.tertiary
                                            },
                                        )
                                        TextButton(onClick = { inspectingRecord = rec }) {
                                            Text(if (isProblem) "上报失败" else "排查/补正")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "命中以下指纹的控件会被引擎 O(1) 自动放行，避免重复误触。可随时撤销。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (suppressions.isEmpty()) {
                    Text(
                        "暂无误识别放行规则。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(suppressions, key = { it.id }) { sup ->
                            val (appName, _) = remember(sup.packageName) { repo.resolveAppMeta(sup.packageName) }
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("$appName · ${sup.ruleId}", fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "id=${sup.viewId.ifEmpty { "-" }} txt=${sup.normalizedText.ifEmpty { "-" }} box=${sup.quantizedBounds.ifEmpty { "-" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        if (sup.note.isNotBlank()) {
                                            Text(sup.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    OutlinedButton(onClick = { repo.deleteSuppression(sup.id) }) { Text("撤销") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    inspectingRecord?.let { rec ->
        HistoryDetailAndCorrectionDialog(
            repo = repo,
            record = rec,
            onDismiss = { inspectingRecord = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryDetailAndCorrectionDialog(
    repo: AppRepository,
    record: SkipHistoryRecord,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var issueMode by remember(record.id) {
        mutableIntStateOf(if (record.execOutcome != ExecutionOutcome.SUCCESS) 0 else 1)
    }
    var correctionTier by remember { mutableIntStateOf(0) }
    var alsoReportFp by remember { mutableStateOf(repo.prefs.isReportGatewayReady) }
    var fpCategory by remember { mutableStateOf("误点普通按钮") }
    var failCategory by remember {
        mutableStateOf(
            when (record.execOutcome) {
                ExecutionOutcome.ACTION_FAILED -> "点击/手势执行失败"
                ExecutionOutcome.INEFFECTIVE -> "已划动/点击但仍卡在广告页"
                ExecutionOutcome.SUCCESS -> "显示已执行但实际没跳过"
            },
        )
    }
    var note by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val fpCategories = listOf("误点普通按钮", "误划正剧/内容", "触发跳转外部", "误关弹窗", "其他")
    val failCategories = listOf("点击/手势执行失败", "已划动/点击但仍卡在广告页", "显示已执行但实际没跳过", "点偏了位置不对", "被倒计时锁住划不动")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("跳过详情与问题补正") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("App: ${record.appName} (${record.packageName}) v${record.targetAppVersion}", style = MaterialTheme.typography.bodySmall)
                Text("页面: ${record.activityName.ifEmpty { "(未知)" }}", style = MaterialTheme.typography.bodySmall)
                Text("命中: ${record.moduleId} / ${record.ruleId}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                Text("动作与状态: ${record.actionType} ${record.actionCoords} · [${record.execOutcome.label}]", style = MaterialTheme.typography.bodySmall)
                if (record.failureDetail.isNotBlank()) {
                    Text("失败详情: ${record.failureDetail}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text("指纹: id=${record.signature.viewId} txt=${record.signature.normalizedText} box=${record.signature.quantizedBounds}", style = MaterialTheme.typography.bodySmall)

                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = issueMode == 0,
                        onClick = { issueMode = 0 },
                        label = { Text("识别到但没跳过去") },
                    )
                    FilterChip(
                        selected = issueMode == 1,
                        onClick = { issueMode = 1 },
                        label = { Text("这是误识别(要放行)") },
                    )
                }

                if (issueMode == 0) {
                    Text("上报「识别命中但操作未成功」（不会把该广告加入误识别白名单）：", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        failCategories.forEach { cat ->
                            FilterChip(selected = failCategory == cat, onClick = { failCategory = cat }, label = { Text(cat) })
                        }
                    }
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("补充说明（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text("选择本地放行粒度：", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    TierRadioRow(
                        selected = correctionTier == 0,
                        title = "仅放行此精确控件指纹（推荐）",
                        desc = "以后在此 App 同位置遇到同控件直接放行，不影响其它广告",
                        onClick = { correctionTier = 0 },
                    )
                    TierRadioRow(
                        selected = correctionTier == 1,
                        title = "在此 App 禁用子规则 ${record.ruleId}",
                        desc = "关闭该子规则，保留同模块其他规则",
                        onClick = { correctionTier = 1 },
                    )
                    TierRadioRow(
                        selected = correctionTier == 2,
                        title = "将 ${record.appName} 加入免检白名单",
                        desc = "彻底跳过此 App 的一切检测",
                        onClick = { correctionTier = 2 },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { alsoReportFp = !alsoReportFp },
                    ) {
                        Checkbox(checked = alsoReportFp, onCheckedChange = { alsoReportFp = it })
                        Text("同时自动上报脱敏信息协助优化", style = MaterialTheme.typography.bodySmall)
                    }
                    if (alsoReportFp) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            fpCategories.forEach { cat ->
                                FilterChip(selected = fpCategory == cat, onClick = { fpCategory = cat }, label = { Text(cat) })
                            }
                        }
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            label = { Text("补充说明（可选）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                statusMsg?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !submitting,
                onClick = {
                    if (issueMode == 0) {
                        submitting = true
                        statusMsg = "正在脱敏上报…"
                        val md = Desensitizer.buildActionFailedMarkdown(
                            record = record,
                            userCategory = failCategory,
                            userNote = note,
                            appVersion = BuildConfig.VERSION_NAME,
                            deviceInfo = GitHubReportUploader.deviceSummary(),
                            autoReported = false,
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
                        scope.launch {
                            when (val out = repo.submitOrEnqueueReport(req, linkedHistoryId = record.id)) {
                                is SubmitOutcome.Sent -> {
                                    submitting = false
                                    Toast.makeText(context, "反馈已送达（#${out.issueNumber ?: ""}）", Toast.LENGTH_SHORT).show()
                                    onDismiss()
                                }
                                is SubmitOutcome.QueuedOffline -> {
                                    submitting = false
                                    Toast.makeText(context, "已加入离线队列，恢复网络后自动补发", Toast.LENGTH_LONG).show()
                                    onDismiss()
                                }
                                is SubmitOutcome.NotConfigured -> {
                                    submitting = false
                                    statusMsg = out.message
                                }
                            }
                        }
                    } else {
                        when (correctionTier) {
                            0 -> repo.markFalsePositiveExact(record, note.ifBlank { fpCategory })
                            1 -> repo.markFalsePositiveDisableRule(record)
                            2 -> repo.markFalsePositiveBypassApp(record)
                        }
                        if (!alsoReportFp) {
                            Toast.makeText(context, "已本地放行生效", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        } else {
                            submitting = true
                            statusMsg = "本地放行已生效，正在上报…"
                            val md = Desensitizer.buildFalsePositiveMarkdown(
                                record = record,
                                userCategory = fpCategory,
                                userNote = note,
                                appVersion = BuildConfig.VERSION_NAME,
                                deviceInfo = GitHubReportUploader.deviceSummary(),
                            )
                            val req = ReportRequest(
                                kind = ReportKind.FALSE_POSITIVE,
                                title = "[误识别] ${record.appName} (${record.packageName}) - ${record.ruleId}",
                                packageName = record.packageName,
                                moduleId = record.moduleId,
                                ruleId = record.ruleId,
                                bodyMarkdown = md,
                                labels = listOf("false-positive", "pkg:${record.packageName}", "rule:${record.ruleId}"),
                            )
                            scope.launch {
                                when (val out = repo.submitOrEnqueueReport(req, linkedHistoryId = record.id)) {
                                    is SubmitOutcome.Sent -> {
                                        submitting = false
                                        Toast.makeText(context, "已本地放行并自动上报", Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    }
                                    is SubmitOutcome.QueuedOffline -> {
                                        submitting = false
                                        Toast.makeText(context, "已本地放行，报告将在联网后自动补发", Toast.LENGTH_LONG).show()
                                        onDismiss()
                                    }
                                    is SubmitOutcome.NotConfigured -> {
                                        submitting = false
                                        statusMsg = "本地放行已生效；${out.message}"
                                    }
                                }
                            }
                        }
                    }
                },
            ) {
                Text(
                    when {
                        issueMode == 0 -> "一键上报失败"
                        alsoReportFp -> "放行并上报"
                        else -> "标记误识别并放行"
                    },
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    val md = if (issueMode == 0) {
                        Desensitizer.buildActionFailedMarkdown(
                            record = record,
                            userCategory = failCategory,
                            userNote = note,
                            appVersion = BuildConfig.VERSION_NAME,
                            deviceInfo = GitHubReportUploader.deviceSummary(),
                            autoReported = false,
                        )
                    } else {
                        Desensitizer.buildFalsePositiveMarkdown(
                            record = record,
                            userCategory = fpCategory,
                            userNote = note,
                            appVersion = BuildConfig.VERSION_NAME,
                            deviceInfo = GitHubReportUploader.deviceSummary(),
                        )
                    }
                    copyToClipboard(context, "adskip_report", md)
                    Toast.makeText(context, "已复制脱敏报告", Toast.LENGTH_SHORT).show()
                }) { Text("复制报告") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}

@Composable
private fun TierRadioRow(selected: Boolean, title: String, desc: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatTime(ts: Long): String {
    val sdf = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
    return sdf.format(Date(ts))
}
