package com.adskip.pro.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adskip.pro.BuildConfig
import com.adskip.pro.PendingMissedReport
import com.adskip.pro.data.AppRepository
import com.adskip.pro.data.SubmitOutcome
import com.adskip.pro.report.Desensitizer
import com.adskip.pro.report.GitHubReportUploader
import com.adskip.pro.report.ReportKind
import com.adskip.pro.report.ReportRequest
import com.adskip.pro.service.KeepAliveManager
import kotlinx.coroutines.launch

@Composable
fun SettingsTab(repo: AppRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pendingCount by repo.pendingReportCount.collectAsState()

    var autoReportFail by remember { mutableStateOf(repo.prefs.autoReportActionFailure) }
    var keepAlive by remember { mutableStateOf(repo.prefs.keepAliveEnabled) }
    var showModulesDialog by remember { mutableStateOf(false) }
    var showGatewayDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1) 主设置分组卡片（iOS / Soft Bento 风格彩色圆角图标行）
        TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            // 失败自动上报
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SoftSquareIcon(
                    icon = Icons.Rounded.CloudUpload,
                    backgroundColor = RiceColors.Mint,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("失败自动上报", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (repo.prefs.isReportGatewayReady) "已就绪 · 脱敏后台上报" else "未配置默认网关",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoReportFail,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        uncheckedBorderColor = Color.Transparent,
                    ),
                    onCheckedChange = { on ->
                        autoReportFail = on
                        repo.prefs.autoReportActionFailure = on
                    },
                )
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                modifier = Modifier.padding(start = 62.dp, end = 16.dp),
            )

            // 自动保活
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SoftSquareIcon(
                    icon = Icons.Rounded.Security,
                    backgroundColor = RiceColors.Amber,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动保活", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text("后台被清理时自动恢复无障碍", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = keepAlive,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        uncheckedBorderColor = Color.Transparent,
                    ),
                    onCheckedChange = { on ->
                        keepAlive = on
                        repo.prefs.keepAliveEnabled = on
                        if (on) KeepAliveManager.scheduleWatch(context)
                        else KeepAliveManager.cancelWatch(context)
                    },
                )
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                modifier = Modifier.padding(start = 62.dp, end = 16.dp),
            )

            // 引擎模块（点击弹窗查看，不再整墙铺开）
            SettingsNavRow(
                icon = Icons.Rounded.Extension,
                iconBg = RiceColors.Sky,
                title = "引擎模块",
                trailingText = "${repo.allModules.size} 个",
                onClick = { showModulesDialog = true },
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                modifier = Modifier.padding(start = 62.dp, end = 16.dp),
            )

            // 清理历史
            SettingsNavRow(
                icon = Icons.Rounded.DeleteOutline,
                iconBg = RiceColors.Violet,
                title = "清理 7 天历史",
                onClick = {
                    repo.clearAllHistory()
                    Toast.makeText(context, "已清空本地跳过历史", Toast.LENGTH_SHORT).show()
                },
            )
        }

        // 2) 高级 / 关于分组卡片
        TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
            if (pendingCount > 0) {
                SettingsNavRow(
                    icon = Icons.Rounded.CloudUpload,
                    iconBg = RiceColors.Coral,
                    title = "补发待发队列",
                    trailingText = "$pendingCount 条",
                    onClick = {
                        repo.flushPendingReportsAsync()
                        Toast.makeText(context, "正在补发 $pendingCount 条离线报告…", Toast.LENGTH_SHORT).show()
                    },
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    modifier = Modifier.padding(start = 62.dp, end = 16.dp),
                )
            }

            SettingsNavRow(
                icon = Icons.Rounded.SettingsEthernet,
                iconBg = Color(0xFF64748B),
                title = "开发者网关",
                trailingText = if (repo.prefs.customReportGatewayUrl.isNotBlank()) "自定义" else "默认",
                onClick = { showGatewayDialog = true },
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                modifier = Modifier.padding(start = 62.dp, end = 16.dp),
            )

            SettingsNavRow(
                icon = Icons.Rounded.AutoAwesome,
                iconBg = RiceColors.Rose,
                title = "关于米跳跳",
                trailingText = "v${BuildConfig.VERSION_NAME}",
                showChevron = false,
                onClick = {
                    Toast.makeText(context, "米跳跳 v${BuildConfig.VERSION_NAME}", Toast.LENGTH_SHORT).show()
                },
            )
        }

        Spacer(Modifier.height(104.dp))
    }

    if (showModulesDialog) {
        AlertDialog(
            onDismissRequest = { showModulesDialog = false },
            title = { Text("内置引擎模块 (${repo.allModules.size})") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    repo.allModules.forEachIndexed { idx, mod ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${mod.moduleId} · ${mod.displayName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                StatusPill(mod.costTier.label)
                            }
                            Text(
                                mod.subRules.joinToString(" · ") { it.name },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (idx != repo.allModules.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showModulesDialog = false }) { Text("关闭") }
            },
        )
    }

    if (showGatewayDialog) {
        var customGatewayUrl by remember { mutableStateOf(repo.prefs.customReportGatewayUrl) }
        var customGatewayKey by remember { mutableStateOf(repo.prefs.customReportGatewayKey) }
        var testing by remember { mutableStateOf(false) }
        var testResult by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showGatewayDialog = false },
            title = { Text("开发者上报网关") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        when {
                            repo.prefs.customReportGatewayUrl.isNotBlank() -> "当前通道：自定义覆写网关"
                            repo.prefs.hasBuiltInGateway -> "当前通道：内置免配置云端通道"
                            else -> "当前未内置默认网关，可在此自定义"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = customGatewayUrl,
                        onValueChange = {
                            customGatewayUrl = it
                            repo.prefs.customReportGatewayUrl = it
                        },
                        label = { Text("自定义网关 URL（留空走内置）") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = customGatewayKey,
                        onValueChange = {
                            customGatewayKey = it
                            repo.prefs.customReportGatewayKey = it
                        },
                        label = { Text("上报口令 X-Report-Key（可选）") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    testResult?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !testing && repo.prefs.isReportGatewayReady,
                    onClick = {
                        testing = true
                        testResult = "正在测试连接…"
                        scope.launch {
                            val req = ReportRequest(
                                kind = ReportKind.MISSED_AD,
                                title = "[连通性测试] 米跳跳 ${BuildConfig.VERSION_NAME}",
                                packageName = context.packageName,
                                moduleId = "TEST",
                                ruleId = "connectivity_check",
                                bodyMarkdown = "来自设备 `${GitHubReportUploader.deviceSummary()}` 的网关连通性测试，可直接关闭。",
                                labels = listOf("test"),
                            )
                            val out = repo.submitOrEnqueueReport(req)
                            testing = false
                            testResult = when (out) {
                                is SubmitOutcome.Sent -> "上报成功！Issue #${out.issueNumber ?: ""}"
                                is SubmitOutcome.QueuedOffline -> out.reason
                                is SubmitOutcome.NotConfigured -> out.message
                            }
                        }
                    },
                ) { Text("测试连通性") }
            },
            dismissButton = {
                TextButton(onClick = { showGatewayDialog = false }) { Text("关闭") }
            },
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconBg: Color,
    title: String,
    trailingText: String? = null,
    showChevron: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SoftSquareIcon(icon = icon, backgroundColor = iconBg)
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MissedAdReportDialog(
    repo: AppRepository,
    pending: PendingMissedReport,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val categories = listOf("插播/倒计时广告", "无文字自绘/试玩广告", "直播带货广告", "开屏/弹窗广告", "摇一摇广告", "其他")
    var category by remember { mutableStateOf(categories.first()) }
    var note by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val previewMd = remember(pending, category, note) {
        Desensitizer.buildMissedAdMarkdown(
            snapshot = pending.snapshot,
            appName = pending.appName,
            targetAppVersion = pending.targetAppVersion,
            routeSummary = pending.routeSummary,
            userCategory = category,
            userNote = note,
            appVersion = BuildConfig.VERSION_NAME,
            deviceInfo = GitHubReportUploader.deviceSummary(),
            diagnosticExtra = pending.diagnosticExtra,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("反馈未跳过的广告") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "已自动抓取 ${pending.appName} 脱敏界面结构，长文本与输入框均已清洗：",
                    style = MaterialTheme.typography.bodySmall,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { cat ->
                        FilterChip(selected = category == cat, onClick = { category = cat }, label = { Text(cat) })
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
                Card(modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                    Text(
                        text = previewMd,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
                    )
                }
                statusMsg?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val req = ReportRequest(
                        kind = ReportKind.MISSED_AD,
                        title = "[漏识别] ${pending.appName} (${pending.snapshot.packageName}) - $category",
                        packageName = pending.snapshot.packageName,
                        moduleId = "MISSED",
                        ruleId = "missed_ad",
                        bodyMarkdown = previewMd,
                        labels = listOf("missed-ad", "pkg:${pending.snapshot.packageName}"),
                    )
                    if (repo.prefs.isReportGatewayReady) {
                        repo.submitReportInBackground(req)
                        Toast.makeText(context, "感谢反馈，正在后台上报", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    } else {
                        statusMsg = "当前安装包未内置默认上报网关，请点「复制报告」手动反馈"
                    }
                },
            ) { Text("一键反馈") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    copyToClipboard(context, "mitiaotiao_missed_report", previewMd)
                    Toast.makeText(context, "已复制脱敏报告", Toast.LENGTH_SHORT).show()
                }) { Text("复制报告") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}
