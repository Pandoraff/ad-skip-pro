package com.adskip.pro.ui

import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
    var showAdvancedGateway by remember { mutableStateOf(false) }
    var customGatewayUrl by remember { mutableStateOf(repo.prefs.customReportGatewayUrl) }
    var customGatewayKey by remember { mutableStateOf(repo.prefs.customReportGatewayKey) }
    var keepAlive by remember { mutableStateOf(repo.prefs.keepAliveEnabled) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionLabel("诊断与上报")
        TonalCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("云端上报通道", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    StatusPill(
                        text = if (repo.prefs.isReportGatewayReady) "已就绪" else "未配置",
                        containerColor = if (repo.prefs.isReportGatewayReady) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (repo.prefs.isReportGatewayReady) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val channelStatus = when {
                    repo.prefs.customReportGatewayUrl.isNotBlank() -> "当前通道：开发者自定义覆写网关"
                    repo.prefs.hasBuiltInGateway -> "当前通道：内置免配置云端通道（后台静默上报）"
                    else -> "当前通道：未注入默认网关（支持复制报告或展开下方配置）"
                }
                Text(
                    channelStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                SwitchRow(
                    title = "操作失败时自动无感上报",
                    subtitle = "识别命中但点击/上滑失败或连续 3 次未生效时，后台自动发送脱敏诊断（同类每日限 1 次，不含任何隐私）",
                    checked = autoReportFail,
                    onCheckedChange = { on ->
                        autoReportFail = on
                        repo.prefs.autoReportActionFailure = on
                    },
                )

                if (pendingCount > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            repo.flushPendingReportsAsync()
                            Toast.makeText(context, "正在补发 $pendingCount 条离线报告…", Toast.LENGTH_SHORT).show()
                        }) { Text("立即补发待发队列 ($pendingCount)") }
                    }
                }

                HorizontalDivider()
                TextButton(onClick = { showAdvancedGateway = !showAdvancedGateway }) {
                    Text(if (showAdvancedGateway) "收起开发者高级网关设置 ▲" else "开发者高级选项：自定义覆写网关 ▼")
                }

                if (showAdvancedGateway) {
                    Text(
                        "正式分发时在 local.properties 写入 report.gateway.url / report.gateway.key 重新编译即可内置进 APK，用户完全无需填写。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = customGatewayUrl,
                        onValueChange = {
                            customGatewayUrl = it
                            repo.prefs.customReportGatewayUrl = it
                        },
                        label = { Text("自定义覆盖网关 URL（留空走内置）") },
                        placeholder = { Text("https://adskip-report.yourname.workers.dev/report") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = customGatewayKey,
                        onValueChange = {
                            customGatewayKey = it
                            repo.prefs.customReportGatewayKey = it
                        },
                        label = { Text("可选上报口令 (X-Report-Key)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = !testing && repo.prefs.isReportGatewayReady,
                        onClick = {
                            testing = true
                            testResult = "正在测试连接…"
                            scope.launch {
                                val req = ReportRequest(
                                    kind = ReportKind.MISSED_AD,
                                    title = "[连通性测试] AdSkip Pro ${BuildConfig.VERSION_NAME}",
                                    packageName = context.packageName,
                                    moduleId = "TEST",
                                    ruleId = "connectivity_check",
                                    bodyMarkdown = "来自设备 `${GitHubReportUploader.deviceSummary()}` 的网关连通性测试，可直接关闭。",
                                    labels = listOf("test"),
                                )
                                val out = repo.submitOrEnqueueReport(req)
                                testing = false
                                testResult = when (out) {
                                    is SubmitOutcome.Sent -> "上报成功！Issue #${out.issueNumber ?: ""} ${out.issueUrl}"
                                    is SubmitOutcome.QueuedOffline -> out.reason
                                    is SubmitOutcome.NotConfigured -> out.message
                                }
                            }
                        },
                    ) { Text("发送测试 Issue") }
                    testResult?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        SectionLabel("保活与数据")
        TonalCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SwitchRow(
                    title = "无障碍防杀自动恢复",
                    subtitle = "需通过 ADB 授予 WRITE_SECURE_SETTINGS；系统清理后台时自动恢复服务",
                    checked = keepAlive,
                    onCheckedChange = { on ->
                        keepAlive = on
                        repo.prefs.keepAliveEnabled = on
                        if (on) KeepAliveManager.scheduleWatch(context)
                        else KeepAliveManager.cancelWatch(context)
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            repo.clearAllHistory()
                            Toast.makeText(context, "已清空本地跳过历史", Toast.LENGTH_SHORT).show()
                        },
                    ) { Text("清空 7 天历史") }
                }
            }
        }

        SectionLabel("内置引擎模块 (${repo.allModules.size})")
        TonalCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            StatusPill(mod.costTier.label)
                        }
                        Text(
                            "子规则(${mod.subRules.size}): ${mod.subRules.joinToString(", ") { it.name }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (idx != repo.allModules.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        }

        Spacer(Modifier.height(104.dp))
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
    val scope = rememberCoroutineScope()
    val categories = listOf("插播/倒计时广告", "无文字自绘/试玩广告", "直播带货广告", "开屏/弹窗广告", "摇一摇广告", "其他")
    var category by remember { mutableStateOf(categories.first()) }
    var note by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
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
                    "已自动抓取 ${pending.appName} (${pending.snapshot.packageName}) 脱敏界面结构，长文本与输入框均已清洗：",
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
                    label = { Text("补充说明（可选，如第几集出现）") },
                    singleLine = true,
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
                enabled = !submitting,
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
                    copyToClipboard(context, "adskip_missed_report", previewMd)
                    Toast.makeText(context, "已复制脱敏报告", Toast.LENGTH_SHORT).show()
                }) { Text("复制报告") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}
