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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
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
        TabRow(
            selectedTabIndex = subTab,
            containerColor = AdSkipColors.Canvas,
            contentColor = AdSkipColors.Emerald,
        ) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("7天历史(${history.size})", fontWeight = FontWeight.Medium) })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("误判豁免(${suppressions.size})", fontWeight = FontWeight.Medium) })
        }

        if (subTab == 0) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("按 App / 包名 / 规则 / 失败原因筛选") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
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
                        color = AdSkipColors.SlateMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(filteredHistory, key = { it.id }) { rec ->
                            val isProblem = rec.execOutcome != ExecutionOutcome.SUCCESS
                            val (cardBg, cardBorder) = when (rec.execOutcome) {
                                ExecutionOutcome.SUCCESS -> AdSkipColors.CardBg to AdSkipColors.CardBorder
                                ExecutionOutcome.INEFFECTIVE -> Color(0xFFFFFBEB) to Color(0xFFFDE68A)
                                ExecutionOutcome.ACTION_FAILED -> Color(0xFFFFF1F2) to Color(0xFFFECDD3)
                            }
                            val (badgeBg, badgeFg) = when (rec.execOutcome) {
                                ExecutionOutcome.SUCCESS -> AdSkipColors.MintWash to AdSkipColors.Emerald
                                ExecutionOutcome.INEFFECTIVE -> AdSkipColors.AmberBg to AdSkipColors.AmberText
                                ExecutionOutcome.ACTION_FAILED -> AdSkipColors.RoseBg to AdSkipColors.RoseText
                            }
                            CleanCard(
                                containerColor = cardBg,
                                borderColor = cardBorder,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { inspectingRecord = rec },
                            ) {
                                Column(modifier = Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("${rec.appName} (${rec.targetAppVersion})", fontWeight = FontWeight.Bold, color = AdSkipColors.SlateTitle)
                                        StatusBadge(text = rec.execOutcome.label, bgColor = badgeBg, textColor = badgeFg)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            "${rec.moduleId} · ${rec.ruleId}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AdSkipColors.Emerald,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(formatTime(rec.timestamp), style = MaterialTheme.typography.labelSmall, color = AdSkipColors.SlateMuted)
                                    }
                                    Text("${rec.matchReason} · ${rec.actionType} ${rec.actionCoords}", style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateBody)
                                    if (rec.failureDetail.isNotBlank()) {
                                        Text(
                                            "诊断: ${rec.failureDetail}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AdSkipColors.RoseText,
                                        )
                                    }
                                    HorizontalDivider(color = AdSkipColors.Divider)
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
                                            color = if (rec.feedbackStatus == FeedbackStatus.NORMAL) AdSkipColors.SlateMuted else AdSkipColors.Teal,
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
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "命中以下指纹的控件会被引擎 O(1) 自动放行，避免重复误触。可随时撤销。",
                    style = MaterialTheme.typography.bodySmall,
                    color = AdSkipColors.SlateMuted,
                )
                if (suppressions.isEmpty()) {
                    Text(
                        "暂无误识别放行规则。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AdSkipColors.SlateMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(suppressions, key = { it.id }) { sup ->
                            val (appName, _) = remember(sup.packageName) { repo.resolveAppMeta(sup.packageName) }
                            CleanCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(15.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("$appName · ${sup.ruleId}", fontWeight = FontWeight.Bold, color = AdSkipColors.SlateTitle)
                                        Text(
                                            "id=${sup.viewId.ifEmpty { "-" }} txt=${sup.normalizedText.ifEmpty { "-" }} box=${sup.quantizedBounds.ifEmpty { "-" }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AdSkipColors.SlateBody,
                                        )
                                        if (sup.note.isNotBlank()) {
                                            Text(sup.note, style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateMuted)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { repo.deleteSuppression(sup.id) },
                                        shape = RoundedCornerShape(999.dp),
                                    ) { Text("撤销") }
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

    // mode: 0 = 识别到但操作未成功/没跳过 (action-failed), 1 = 误识别放行 (false-positive)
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
                // 问题分流：操作未成功 vs 误识别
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
                        // 上报操作失败 / 未生效（后台非阻塞发送，弹窗立即关闭）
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
                        if (repo.prefs.isReportGatewayReady) {
                            repo.submitReportInBackground(req, linkedHistoryId = record.id)
                            Toast.makeText(context, "已提交，正在后台上报", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        } else {
                            statusMsg = "当前安装包未内置默认上报网关，请点「复制报告」手动反馈"
                        }
                    } else {
                        // 误识别放行（+ 可选后台非阻塞上报）
                        when (correctionTier) {
                            0 -> repo.markFalsePositiveExact(record, note.ifBlank { fpCategory })
                            1 -> repo.markFalsePositiveDisableRule(record)
                            2 -> repo.markFalsePositiveBypassApp(record)
                        }
                        if (!alsoReportFp) {
                            Toast.makeText(context, "已本地放行生效", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        } else {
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
                            if (repo.prefs.isReportGatewayReady) {
                                repo.submitReportInBackground(req, linkedHistoryId = record.id)
                                Toast.makeText(context, "已本地放行，正在后台上报", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                Toast.makeText(context, "已本地放行（未配置上报网关）", Toast.LENGTH_SHORT).show()
                                onDismiss()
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
