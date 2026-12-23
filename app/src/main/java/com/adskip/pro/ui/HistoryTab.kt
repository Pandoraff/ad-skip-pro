package com.adskip.pro.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adskip.pro.BuildConfig
import com.adskip.pro.core.model.ExecutionOutcome
import com.adskip.pro.core.model.FeedbackStatus
import com.adskip.pro.core.model.SkipHistoryRecord
import com.adskip.pro.data.AppRepository
import com.adskip.pro.report.Desensitizer
import com.adskip.pro.report.GitHubReportUploader
import com.adskip.pro.report.ReportKind
import com.adskip.pro.report.ReportRequest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun HistoryTab(repo: AppRepository) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val history by repo.history.collectAsState()
    val suppressions by repo.suppressions.collectAsState()
    var subTab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    // 0=全部, 1=失败/未生效, 2=已放行/已上报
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

    val groupedByDay = remember(filteredHistory) {
        val todayStart = dayStartMillis(0)
        val yesterdayStart = dayStartMillis(-1)
        filteredHistory.groupBy { rec ->
            when {
                rec.timestamp >= todayStart -> "今天"
                rec.timestamp >= yesterdayStart -> "昨天"
                else -> "更早"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (suppressions.isNotEmpty()) {
            PillSegmentedControl(
                options = listOf("7天记录 (${history.size})", "误判豁免 (${suppressions.size})"),
                selectedIndex = subTab,
                onSelect = { subTab = it },
            )
        }

        if (subTab == 0) {
            // 圆角无边框搜索胶囊
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("搜索记录或 App") },
                leadingIcon = {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                singleLine = true,
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = if (isDark) MaterialTheme.colorScheme.surfaceContainer else Color(0xFFEFEEE9),
                    unfocusedContainerColor = if (isDark) MaterialTheme.colorScheme.surfaceContainer else Color(0xFFEFEEE9),
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            // 简洁胶囊筛选标签
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chips = listOf(
                    0 to "全部",
                    1 to if (failedCount > 0) "失败 $failedCount" else "失败",
                    2 to "已放行",
                )
                chips.forEach { (mode, label) ->
                    val active = filterMode == mode
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (active) {
                                    if (isDark) Color(0xFF14352A) else RiceColors.MintSoft
                                } else {
                                    if (isDark) MaterialTheme.colorScheme.surfaceContainer else Color(0xFFEFEEE9)
                                },
                            )
                            .clickable { filterMode = mode }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (filteredHistory.isEmpty()) {
                TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
                    Text(
                        "暂无符合条件的记录，跳过记录会自动保留 7 天。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp),
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 104.dp),
                ) {
                    val orderedDays = listOf("今天", "昨天", "更早").filter { groupedByDay.containsKey(it) }
                    orderedDays.forEach { dayTitle ->
                        val dayItems = groupedByDay[dayTitle].orEmpty()
                        item(key = "header_$dayTitle") {
                            SectionLabel(dayTitle)
                        }
                        item(key = "group_$dayTitle") {
                            TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                                dayItems.forEachIndexed { idx, rec ->
                                    val dotColor = when (rec.execOutcome) {
                                        ExecutionOutcome.SUCCESS -> RiceColors.Mint
                                        ExecutionOutcome.INEFFECTIVE -> RiceColors.Amber
                                        ExecutionOutcome.ACTION_FAILED -> MaterialTheme.colorScheme.error
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { inspectingRecord = rec }
                                            .padding(horizontal = 16.dp, vertical = 13.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        AppBadgeIcon(packageName = rec.packageName, appName = rec.appName, size = 38.dp)
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = rec.appName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                            )
                                            Text(
                                                text = conciseActionSummary(rec),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                        }
                                        Text(
                                            text = formatShortTime(rec.timestamp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(dotColor),
                                        )
                                    }
                                    if (idx != dayItems.lastIndex) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                            modifier = Modifier.padding(start = 66.dp, end = 16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 104.dp),
            ) {
                items(suppressions, key = { it.id }) { sup ->
                    val (appName, _) = remember(sup.packageName) { repo.resolveAppMeta(sup.packageName) }
                    TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AppBadgeIcon(packageName = sup.packageName, appName = appName, size = 38.dp)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(appName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    sup.note.ifBlank { sup.normalizedText.ifBlank { sup.ruleId } },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            TextButton(onClick = { repo.deleteSuppression(sup.id) }) { Text("撤销") }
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

private fun conciseActionSummary(rec: SkipHistoryRecord): String {
    return when {
        rec.execOutcome == ExecutionOutcome.ACTION_FAILED -> "点击未成功 · ${rec.matchReason}"
        rec.execOutcome == ExecutionOutcome.INEFFECTIVE -> "执行后未离开广告页"
        rec.feedbackStatus == FeedbackStatus.MARKED_FALSE_POSITIVE -> "已本地放行"
        rec.feedbackStatus == FeedbackStatus.REPORTED -> "已上报排查"
        else -> rec.matchReason.ifBlank { "已跳过" }
    }
}

private fun dayStartMillis(dayOffset: Int): Long {
    val cal = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, dayOffset)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryDetailAndCorrectionDialog(
    repo: AppRepository,
    record: SkipHistoryRecord,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current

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
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val fpCategories = listOf("误点普通按钮", "误划正剧/内容", "触发跳转外部", "误关弹窗", "其他")
    val failCategories = listOf("点击/手势执行失败", "已划动/点击但仍卡在广告页", "显示已执行但实际没跳过", "点偏了位置不对", "被倒计时锁住划不动")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppBadgeIcon(packageName = record.packageName, appName = record.appName, size = 34.dp)
                Column {
                    Text(record.appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${record.moduleId} · ${record.ruleId}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("动作: ${record.actionType} ${record.actionCoords} · [${record.execOutcome.label}]", style = MaterialTheme.typography.bodySmall)
                Text("页面: ${record.activityName.ifEmpty { "(未知)" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (record.failureDetail.isNotBlank()) {
                    Text("诊断: ${record.failureDetail}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text(
                    "指纹: id=${record.signature.viewId} txt=${record.signature.normalizedText} box=${record.signature.quantizedBounds}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = issueMode == 0, onClick = { issueMode = 0 }, label = { Text("没跳过去") })
                    FilterChip(selected = issueMode == 1, onClick = { issueMode = 1 }, label = { Text("误识别放行") })
                }

                if (issueMode == 0) {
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
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    TierRadioRow(
                        selected = correctionTier == 0,
                        title = "仅放行此精确控件指纹（推荐）",
                        desc = "以后同位置遇到同控件直接放行",
                        onClick = { correctionTier = 0 },
                    )
                    TierRadioRow(
                        selected = correctionTier == 1,
                        title = "在此 App 禁用子规则 ${record.ruleId}",
                        desc = "保留同模块其他规则",
                        onClick = { correctionTier = 1 },
                    )
                    TierRadioRow(
                        selected = correctionTier == 2,
                        title = "将 ${record.appName} 加入免检白名单",
                        desc = "彻底跳过此 App",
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
                            shape = RoundedCornerShape(16.dp),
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
                onClick = {
                    if (issueMode == 0) {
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
                            statusMsg = "当前安装包未内置默认上报网关，请点「复制报告」"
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
                            } else {
                                Toast.makeText(context, "已本地放行（未配置上报网关）", Toast.LENGTH_SHORT).show()
                            }
                            onDismiss()
                        }
                    }
                },
            ) {
                Text(
                    when {
                        issueMode == 0 -> "上报失败"
                        alsoReportFp -> "放行并上报"
                        else -> "标记放行"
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
                    copyToClipboard(context, "mitiaotiao_report", md)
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
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatShortTime(ts: Long): String {
    val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
    return sdf.format(Date(ts))
}
